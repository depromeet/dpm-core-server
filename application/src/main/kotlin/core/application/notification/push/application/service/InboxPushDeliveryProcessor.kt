package core.application.notification.push.application.service

import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.push.aggregate.InboxPushDelivery
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.port.outbound.InboxPushProviderPort
import core.domain.notification.push.port.outbound.InboxPushSendGuard
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushMessage
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * 발송 작업 하나를 처리한다. 커밋 직후의 즉시 시도와 복구 주기, 예약 발송이 모두 이 경로를 쓴다.
 *
 * 한 요청에 담을 수 있는 기기 수([InboxPushPolicy.SEND_BATCH_SIZE])만큼씩 묶어, 묶음마다 세 단계를 거친다.
 * 1. 준비(짧은 트랜잭션): 작업을 선점하거나, 다음 묶음이면 선점이 그대로일 때 선점 만료 시각을 다시 잡는다. 그 시점의
 *    유효 시간·수신자 상태·원본 상태·기기 소유자를 다시 확인한 뒤 이번 묶음의 기기만 SENDING 으로 남기고 커밋한다.
 *    유효 시간은 선점할 때 읽은 시각이 아니라 확인하는 시점의 시각으로 판정한다. 잠금을 기다리거나 원본을 확인하는
 *    동안에도 시간이 흐르기 때문이다.
 *    이 트랜잭션은 READ COMMITTED 로 연다. 기본 격리 수준(REPEATABLE READ)에서는 선점 직후 작업을 읽을 때 정해진
 *    시점의 내용만 보여, 그 뒤에 커밋된 토큰 이동이나 탈퇴를 놓친 채 보낼 수 있다.
 * 2. 전송(트랜잭션 없음): DB 잠금과 연결을 쥐지 않은 채 공급자를 호출한다. 요청은 한 번만 보낸다.
 *    호출 직전에 유효 시간을 한 번 더 본다. 준비를 커밋한 뒤에 지났으면 호출하지 않고, 선점이 그대로일 때만 이번 묶음과
 *    아직 요청하지 않은 기기를 만료로 닫는다.
 * 3. 기록(짧은 트랜잭션): 선점이 그대로인지 확인하고 그 묶음의 기기별 결과를 남긴다.
 * 마지막 묶음을 기록할 때 기기별 행의 상태를 보고 작업을 끝내거나 재시도를 예약한다.
 * 기기가 한 묶음 이하면 트랜잭션은 선점·준비와 기록·마무리 두 번뿐이다.
 *
 * 아직 요청하지 않은 묶음의 기기는 행이 없거나 RETRY_WAITING 으로 남는다. 그래서 앞 묶음을 기다리는 동안 유효 시간이
 * 지나거나 기기 주인이 바뀌면 뒤 묶음은 보내지 않고, 중간에 서버가 중단되거나 선점을 잃으면 이어받은 실행자가
 * 요청이 나갔을 수 있는 묶음만 접수 불명으로 두고 나머지 기기에 보낸다.
 *
 * 보장하는 것
 * - 한 작업은 한 번에 한 실행자만 처리한다(선점은 DB 의 행 잠금과 조건부 UPDATE 로 정한다).
 * - 접수됐거나(TICKETED 이후) 접수 여부를 모르는(UNCERTAIN) 기기에는 같은 작업으로 다시 보내지 않는다.
 *   다시 보내는 것은 공급자가 받지 않은 것이 분명한 기기(RETRY_WAITING)뿐이고, 횟수와 유효 시간으로 제한한다.
 *   횟수는 작업의 시도 횟수와 기기별 요청 횟수 둘 다 [InboxPushPolicy.MAX_ATTEMPTS] 를 넘지 않는다.
 *   한 번의 처리 안에서는 같은 기기에 두 번 요청하지 않는다.
 * - 커밋된 작업은 서버가 중단돼도 DB 에 남아 복구 주기가 이어서 처리한다.
 * - 탈퇴했거나 삭제 처리된 수신자에게는 보내지 않는다.
 *
 * 보장하지 못하는 것
 * - 단말에서 정확히 한 번 수신: 전송(2)과 기록(3) 사이에 서버가 중단되면 실제로는 접수됐어도 결과를 남기지 못한다.
 *   이런 기기는 다음 선점 때 UNCERTAIN 으로 바꾸고 다시 보내지 않으므로, 공급자가 받지 못했던 경우에는 알림이 빠진다.
 *   반대로 429·5xx 응답 뒤의 재시도는 공급자가 실제로는 처리했던 경우 단말에 두 번 갈 수 있다.
 * - 단말 수신 확인: 영수증이 정상이어도 FCM/APNs 가 받았다는 뜻일 뿐이다.
 *
 * 토큰 원문과 알림 문구는 로그에 남기지 않는다. 로그에는 작업 ID, 건수, 상태, 오류 코드만 쓴다.
 */
@Service
class InboxPushDeliveryProcessor(
    private val inboxPushDeliveryPersistencePort: InboxPushDeliveryPersistencePort,
    private val notificationPersistencePort: NotificationPersistencePort,
    private val memberPersistencePort: MemberPersistencePort,
    private val inboxPushProviderPort: InboxPushProviderPort,
    guards: List<InboxPushSendGuard>,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    private val invalidTokenRemover = InboxPushInvalidTokenRemover(notificationPersistencePort)

    /**
     * 준비 단계 전용. 발송 조건을 그 시점에 커밋된 내용으로 확인하도록 READ COMMITTED 로 연다.
     * 결과를 기록하는 트랜잭션은 잠금 읽기와 조건부 변경만 하므로 기본 격리 수준 그대로 둔다.
     */
    private val prepareTransaction =
        TransactionTemplate(requireNotNull(transactionTemplate.transactionManager), transactionTemplate).apply {
            isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
        }

    private val sendGuards: Map<InboxNotificationArea, InboxPushSendGuard> =
        guards.associateBy { it.area }.also { byArea ->
            require(byArea.size == guards.size) { "영역마다 InboxPushSendGuard 는 하나만 등록할 수 있습니다" }
        }

    fun process(id: InboxPushDeliveryId): InboxPushProcessResult {
        // 바깥 트랜잭션에 묶이면 외부 호출 동안 선점 행의 잠금과 DB 연결을 쥐게 된다.
        check(!TransactionSynchronizationManager.isActualTransactionActive()) {
            "Push delivery must be processed outside of a transaction"
        }
        val claimToken = UUID.randomUUID().toString()
        val progress = Progress()
        var step =
            try {
                requireNotNull(prepareTransaction.execute { claimAndPrepare(id, claimToken, progress) })
            } catch (e: RuntimeException) {
                logger.error(e) { "inbox push could not be prepared: deliveryId=$id" }
                postponeUnclaimed(id)
                return InboxPushProcessResult.PREPARE_FAILED
            }
        while (true) {
            val batch =
                when (val current = step) {
                    is Step.Finished -> return current.result
                    is Step.Batch -> current
                }
            if (!clock.instant().isBefore(batch.delivery.validUntil)) return expireUnsent(batch, progress)
            // 결과와 상관없이 이번 처리에서는 이 기기들에 다시 요청하지 않는다.
            progress.attempted += batch.targets.map { it.tokenHash }
            val outcomes = send(batch)
            if (outcomes.values.any { it is DeviceOutcome.Retry && it.providerUnavailable }) {
                progress.providerUnavailable = true
            }
            record(batch, outcomes, progress)?.let { return it }
            step =
                try {
                    requireNotNull(prepareTransaction.execute { prepareNext(batch.delivery, progress) })
                } catch (e: RuntimeException) {
                    logger.error(e) { "inbox push next batch could not be prepared: deliveryId=$id" }
                    releaseClaimed(batch.delivery)
                    return InboxPushProcessResult.PREPARE_FAILED
                }
        }
    }

    private fun claimAndPrepare(
        id: InboxPushDeliveryId,
        claimToken: String,
        progress: Progress,
    ): Step {
        val now = clock.instant()
        val delivery =
            inboxPushDeliveryPersistencePort.claim(id, claimToken, now, now.plus(InboxPushPolicy.CLAIM_LEASE))
                ?: return Step.Finished(InboxPushProcessResult.NOT_CLAIMED)

        // 이전 선점이 응답을 기록하지 못하고 끝났다면 요청이 나갔는지 알 수 없다. 다시 보내지 않고 접수 불명으로 남긴다.
        // 묶음 단위로만 SENDING 을 남기므로 여기 해당하는 것은 요청 중이던 묶음 하나의 기기뿐이다.
        val interrupted =
            inboxPushDeliveryPersistencePort.transitionDevices(
                id = id,
                from = InboxPushDeviceStatus.SENDING,
                to = InboxPushDeviceStatus.UNCERTAIN,
                errorCode = ERROR_INTERRUPTED,
                now = now,
            )
        if (interrupted > 0) {
            logger.warn { "inbox push left uncertain after interrupted attempt: deliveryId=$id, devices=$interrupted" }
        }
        return prepareBatch(delivery, progress)
    }

    /**
     * 다음 묶음을 준비한다. 선점이 그대로면 선점 만료 시각을 지금부터 다시 잡는다. 다시 잡지 않으면 묶음이 여러 개일 때
     * 뒤 묶음을 보내는 도중에 만료돼 다른 실행자가 이어받고, 응답을 기다리던 묶음이 접수 불명으로 정리된다.
     * 앞 묶음을 보내는 동안 다른 실행자가 이어받았으면 남은 묶음은 보내지 않는다.
     */
    private fun prepareNext(
        delivery: InboxPushDelivery,
        progress: Progress,
    ): Step {
        val now = clock.instant()
        val renewed =
            inboxPushDeliveryPersistencePort.renewClaim(
                id = delivery.id,
                claimToken = delivery.claimToken,
                now = now,
                claimedUntil = now.plus(InboxPushPolicy.CLAIM_LEASE),
            )
        if (!renewed) {
            logger.warn { "inbox push stopped because the claim was lost: deliveryId=${delivery.id}" }
            return Step.Finished(InboxPushProcessResult.CLAIM_LOST)
        }
        return prepareBatch(delivery, progress)
    }

    /**
     * 작업 행을 잠근 트랜잭션 안에서 발송 조건을 지금 시각으로 다시 확인하고 이번에 보낼 묶음 하나를 SENDING 으로 남긴다.
     * 더 보낼 기기가 없으면 작업을 마무리한다.
     *
     * 시각은 선점·갱신 때 읽은 값을 넘겨받지 않고 여기서 다시 읽는다. 선점은 행 잠금을 기다릴 수 있고 발송 조건 확인은
     * 원본을 조회하므로, 앞에서 읽은 시각으로 판정하면 그사이 유효 시간이 지난 작업을 보내게 된다.
     */
    private fun prepareBatch(
        delivery: InboxPushDelivery,
        progress: Progress,
    ): Step {
        val id = delivery.id
        closeReason(delivery)?.let { reason ->
            close(delivery, reason, clock.instant())
            return Step.Finished(progress.resultWithoutRetry())
        }
        val now = clock.instant()

        // 지금 이 회원에게만 등록된 토큰. 로그아웃했거나 다른 계정으로 넘어간 기기는 여기서 빠진다.
        val registered = currentTargets(delivery).associateBy { it.tokenHash }
        val devices = inboxPushDeliveryPersistencePort.findDevices(id).associateBy { it.tokenHash }

        val waiting = devices.values.filter { it.status == InboxPushDeviceStatus.RETRY_WAITING }
        val removed = waiting.filter { it.tokenHash !in registered }.map { it.tokenHash }
        if (removed.isNotEmpty()) {
            inboxPushDeliveryPersistencePort.transitionDevices(
                id = id,
                from = InboxPushDeviceStatus.RETRY_WAITING,
                to = InboxPushDeviceStatus.CANCELLED,
                errorCode = ERROR_TOKEN_REMOVED,
                now = now,
                tokenHashes = removed,
            )
        }

        // 기기별 요청 횟수에도 작업과 같은 상한을 둔다. 뒤 묶음을 준비하다 예외가 나 선점을 풀 때는 작업의 시도 횟수를
        // 따지지 않고 다음 시도를 예약하므로, 그런 일이 되풀이되면 작업의 상한만으로는 같은 기기에 요청이 계속 나간다.
        val exhausted =
            waiting
                .filter { it.tokenHash in registered && it.attemptCount >= InboxPushPolicy.MAX_ATTEMPTS }
                .map { it.tokenHash }
                .toSet()
        if (exhausted.isNotEmpty()) {
            inboxPushDeliveryPersistencePort.transitionDevices(
                id = id,
                from = InboxPushDeviceStatus.RETRY_WAITING,
                to = CloseReason.RETRY_EXHAUSTED.deviceStatus,
                errorCode = CloseReason.RETRY_EXHAUSTED.errorCode,
                now = now,
                tokenHashes = exhausted,
            )
            logger.warn { "inbox push gave up at the device request limit: deliveryId=$id, devices=${exhausted.size}" }
        }

        // 아직 보낸 적이 없거나 공급자가 받지 않은 기기만 보낸다. 접수됐거나 접수 여부를 모르는 기기,
        // 요청 횟수를 다 쓴 기기, 이번 처리에서 이미 요청한 기기는 건너뛴다.
        val remaining =
            registered.values
                .filter { it.tokenHash !in progress.attempted && it.tokenHash !in exhausted }
                .filter { target ->
                    val row = devices[target.tokenHash]
                    row == null || row.status == InboxPushDeviceStatus.RETRY_WAITING
                }.sortedBy { it.tokenHash }
        if (remaining.isEmpty()) return Step.Finished(settle(delivery, progress, now))

        val targets = remaining.take(InboxPushPolicy.SEND_BATCH_SIZE)
        inboxPushDeliveryPersistencePort.markSending(id, targets.associate { it.tokenHash to it.registrationId }, now)
        return Step.Batch(delivery, targets, last = remaining.size == targets.size)
    }

    /**
     * 보내면 안 되는 이유. 보낼 수 있으면 null.
     * 유효 시간은 수신자와 원본을 확인하기 전과 후에 각각 그때의 시각으로 본다.
     */
    private fun closeReason(delivery: InboxPushDelivery): CloseReason? {
        if (!clock.instant().isBefore(delivery.validUntil)) return CloseReason.EXPIRED
        // 탈퇴하면 회원 행은 삭제 표시만 되고 푸시 토큰은 남는다. 로그인 가능 여부와 같은 조건(삭제되지 않았고
        // 탈퇴 상태가 아님)으로 걸러 낸다. 가입 대기나 수료 같은 다른 상태는 여기서 막지 않는다.
        if (!memberPersistencePort.isLoginAvailable(delivery.recipientId.value)) return CloseReason.RECIPIENT_WITHDRAWN
        val guard = sendGuards[delivery.area]
        if (guard != null && !guard.canSend(delivery.recipientId, delivery.type, delivery.target)) {
            return CloseReason.SOURCE_INVALID
        }
        if (!clock.instant().isBefore(delivery.validUntil)) return CloseReason.EXPIRED
        return null
    }

    private fun currentTargets(delivery: InboxPushDelivery): List<Target> {
        val exclusive = notificationPersistencePort.findTokensForRecipients(listOf(delivery.recipientId)).toSet()
        if (exclusive.isEmpty()) return emptyList()
        return notificationPersistencePort.findByMemberId(delivery.recipientId)
            .filter { it.token in exclusive }
            .mapNotNull { registration ->
                registration.id?.let { id ->
                    Target(
                        tokenHash = InboxPushDeviceToken.hash(registration.token),
                        token = registration.token,
                        registrationId = id.value,
                    )
                }
            }
    }

    private fun close(
        delivery: InboxPushDelivery,
        reason: CloseReason,
        now: Instant,
    ) {
        inboxPushDeliveryPersistencePort.transitionDevices(
            id = delivery.id,
            from = InboxPushDeviceStatus.RETRY_WAITING,
            to = reason.deviceStatus,
            errorCode = reason.errorCode,
            now = now,
        )
        inboxPushDeliveryPersistencePort.finish(delivery.id, delivery.claimToken, reason.deliveryStatus, now)
        logger.info { "inbox push closed: deliveryId=${delivery.id}, status=${reason.deliveryStatus}, reason=$reason" }
    }

    /**
     * 준비를 커밋한 뒤 공급자를 호출하기 전에 유효 시간이 지난 묶음을 닫는다. 이 묶음은 요청이 나가지 않은 것이 분명하므로
     * SENDING 으로 두지 않는다. 그대로 두면 선점이 만료된 뒤 접수 불명으로 정리돼, 보내지 않은 기기가 요청이 나갔을 수 있는
     * 기기로 남는다.
     *
     * 선점이 그대로일 때만 닫는다. 다른 실행자가 이어받았으면 SENDING 을 그 실행자가 정리하므로 아무것도 바꾸지 않는다.
     * 닫는 것은 이번 묶음의 SENDING 과 아직 요청하지 않은 RETRY_WAITING 뿐이고, 앞 묶음에서 접수됐거나 접수 불명으로 남은
     * 기기는 그대로 둔다. 끝내 닫지 못하면 이 묶음은 SENDING 으로 남아 선점이 만료된 뒤 접수 불명으로 정리된다.
     */
    private fun expireUnsent(
        batch: Step.Batch,
        progress: Progress,
    ): InboxPushProcessResult {
        val delivery = batch.delivery
        var lastFailure: RuntimeException? = null
        repeat(RECORD_ATTEMPTS) {
            try {
                return requireNotNull(
                    transactionTemplate.execute {
                        if (!inboxPushDeliveryPersistencePort.holdsClaim(delivery.id, delivery.claimToken)) {
                            logger.warn { "inbox push expired after the claim was lost: deliveryId=${delivery.id}" }
                            InboxPushProcessResult.CLAIM_LOST
                        } else {
                            val now = clock.instant()
                            inboxPushDeliveryPersistencePort.transitionDevices(
                                id = delivery.id,
                                from = InboxPushDeviceStatus.SENDING,
                                to = CloseReason.EXPIRED.deviceStatus,
                                errorCode = CloseReason.EXPIRED.errorCode,
                                now = now,
                                tokenHashes = batch.targets.map { it.tokenHash },
                            )
                            close(delivery, CloseReason.EXPIRED, now)
                            progress.resultWithoutRetry()
                        }
                    },
                )
            } catch (e: RuntimeException) {
                lastFailure = e
            }
        }
        logger.error(lastFailure) { "inbox push could not be expired before sending: deliveryId=${delivery.id}" }
        return InboxPushProcessResult.RECORD_FAILED
    }

    private fun send(batch: Step.Batch): Map<Target, DeviceOutcome> {
        val delivery = batch.delivery
        val data =
            mapOf(
                "type" to delivery.type,
                "area" to delivery.area.name,
                "inboxNotificationId" to delivery.inboxNotificationId.value,
                "targetType" to delivery.target.type,
                "targetId" to delivery.target.id,
            )
        val messages =
            batch.targets.map { target ->
                InboxPushMessage(
                    token = target.token,
                    title = delivery.title,
                    body = delivery.body,
                    data = data,
                    expiresAt = delivery.validUntil,
                )
            }
        val result =
            try {
                inboxPushProviderPort.send(messages)
            } catch (e: RuntimeException) {
                // 요청이 나갔는지 알 수 없다. 예외 메시지에 요청 내용이 섞일 수 있어 종류만 남긴다.
                val error = e.javaClass.name
                logger.warn { "inbox push provider call failed: deliveryId=${delivery.id}, error=$error" }
                InboxPushSendResult.Uncertain(ERROR_CLIENT_FAILURE)
            }
        val duplicatedTicketIds = duplicatedTicketIds(result)
        val outcomes = LinkedHashMap<Target, DeviceOutcome>()
        batch.targets.forEachIndexed { index, target ->
            outcomes[target] = outcomeOf(result, index, batch.targets.size, duplicatedTicketIds)
        }
        return outcomes
    }

    /** 한 응답 안에서 둘 이상의 기기에 붙은 티켓 ID. 티켓은 메시지마다 하나라서 정상 응답에서는 겹치지 않는다. */
    private fun duplicatedTicketIds(result: InboxPushSendResult): Set<String> {
        if (result !is InboxPushSendResult.Responded) return emptySet()
        return result.tickets
            .mapNotNull { (it as? InboxPushTicket.Accepted)?.ticketId }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
    }

    private fun outcomeOf(
        result: InboxPushSendResult,
        index: Int,
        requested: Int,
        duplicatedTicketIds: Set<String>,
    ): DeviceOutcome =
        when (result) {
            is InboxPushSendResult.Retryable -> DeviceOutcome.Retry(result.reason, providerUnavailable = true)
            is InboxPushSendResult.Rejected -> DeviceOutcome.Rejected(result.reason)
            is InboxPushSendResult.Uncertain -> DeviceOutcome.Uncertain(result.reason)
            is InboxPushSendResult.Responded ->
                if (result.tickets.size != requested) {
                    // 티켓을 메시지와 짝지을 수 없으면 어느 기기가 접수됐는지 알 수 없다.
                    DeviceOutcome.Uncertain(ERROR_TICKET_COUNT_MISMATCH)
                } else {
                    when (val ticket = result.tickets[index]) {
                        is InboxPushTicket.Accepted -> acceptedOutcome(ticket.ticketId, duplicatedTicketIds)
                        InboxPushTicket.DeviceNotRegistered -> DeviceOutcome.TokenInvalid
                        is InboxPushTicket.Throttled -> DeviceOutcome.Retry(ticket.code, providerUnavailable = false)
                        is InboxPushTicket.Rejected -> DeviceOutcome.Rejected(ticket.code)
                        // 접수됐는지 거부됐는지 알 수 없다. 다시 보내지 않고 토큰도 지우지 않는다.
                        InboxPushTicket.Unrecognized -> DeviceOutcome.Uncertain(ERROR_TICKET_STATUS_UNKNOWN)
                    }
                }
        }

    /**
     * 접수됐다고 답한 티켓의 결과. 티켓 ID 로 영수증을 확인할 수 없으면 접수로 닫지 않는다. 접수로 닫아 두면 확인되지 않은 채
     * 정상으로 보이므로 접수 불명으로 남긴다. 어느 쪽이든 다시 보내지는 않는다.
     * - 티켓 ID 가 없으면 영수증을 조회할 수 없다.
     * - 같은 ID 가 한 응답의 여러 기기에 붙어 있으면 그 ID 의 영수증이 어느 기기의 것인지 알 수 없다.
     * - 저장 한도를 넘는 ID 는 남길 수 없다. 그대로 기록하면 그 행에서 예외가 나 같은 묶음의 다른 기기 결과까지
     *   롤백되므로, 기록 트랜잭션에 들어가기 전에 여기서 걸러 그 기기만 접수 불명으로 둔다. 잘라서 저장하지 않는다.
     *   잘린 ID 로는 영수증을 찾을 수 없다. ID 원문은 로그에 남기지 않는다.
     */
    private fun acceptedOutcome(
        ticketId: String?,
        duplicatedTicketIds: Set<String>,
    ): DeviceOutcome =
        when {
            ticketId == null -> DeviceOutcome.Uncertain(ERROR_TICKET_ID_MISSING)
            ticketId in duplicatedTicketIds -> DeviceOutcome.Uncertain(ERROR_TICKET_ID_DUPLICATED)
            !InboxPushPolicy.isStorableTicketId(ticketId) -> DeviceOutcome.Uncertain(ERROR_TICKET_ID_TOO_LONG)
            else -> DeviceOutcome.Ticketed(ticketId)
        }

    /**
     * 묶음 하나의 결과를 남긴다. 전송이 끝난 뒤라 실패하면 그 결과를 잃는다. 교착 같은 일시 오류에 대비해 몇 번 다시 시도한다.
     * 끝내 기록하지 못하면 그 묶음의 기기는 SENDING 으로 남고, 선점이 만료된 뒤 접수 불명으로 정리된다.
     *
     * @return 처리가 끝났으면 그 결과, 보낼 묶음이 남았으면 null
     */
    private fun record(
        batch: Step.Batch,
        outcomes: Map<Target, DeviceOutcome>,
        progress: Progress,
    ): InboxPushProcessResult? {
        var lastFailure: RuntimeException? = null
        repeat(RECORD_ATTEMPTS) {
            try {
                return transactionTemplate.execute { recordOutcomes(batch, outcomes, progress) }
            } catch (e: RuntimeException) {
                lastFailure = e
            }
        }
        logger.error(lastFailure) { "inbox push result could not be recorded: deliveryId=${batch.delivery.id}" }
        return InboxPushProcessResult.RECORD_FAILED
    }

    private fun recordOutcomes(
        batch: Step.Batch,
        outcomes: Map<Target, DeviceOutcome>,
        progress: Progress,
    ): InboxPushProcessResult? {
        val delivery = batch.delivery
        val now = clock.instant()
        val id = delivery.id
        if (!inboxPushDeliveryPersistencePort.holdsClaim(id, delivery.claimToken)) {
            // 선점이 만료돼 다른 실행자가 이어받았거나 회원 삭제로 작업이 지워졌다. 늦게 온 결과는 쓰지 않는다.
            logger.warn { "inbox push result dropped because the claim was lost: deliveryId=$id" }
            return InboxPushProcessResult.CLAIM_LOST
        }

        outcomes.forEach { (target, outcome) ->
            when (outcome) {
                is DeviceOutcome.Ticketed ->
                    inboxPushDeliveryPersistencePort.markTicketed(
                        id = id,
                        tokenHash = target.tokenHash,
                        ticketId = outcome.ticketId,
                        ticketedAt = now,
                        receiptCheckAfter = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY),
                    )
                is DeviceOutcome.Retry -> transition(id, target, InboxPushDeviceStatus.RETRY_WAITING, outcome.code, now)
                is DeviceOutcome.Uncertain -> transition(id, target, InboxPushDeviceStatus.UNCERTAIN, outcome.code, now)
                is DeviceOutcome.Rejected -> transition(id, target, InboxPushDeviceStatus.REJECTED, outcome.code, now)
                DeviceOutcome.TokenInvalid -> {
                    transition(id, target, InboxPushDeviceStatus.TOKEN_INVALID, ERROR_DEVICE_NOT_REGISTERED, now)
                    // 무효가 된 그 기기만 뺀다. 요청한 뒤에 같은 토큰이 새로 등록됐다면 그 등록은 남긴다.
                    invalidTokenRemover.remove(delivery.recipientId, target.registrationId)
                }
            }
        }
        progress.requested = true

        val summary = outcomes.values.groupingBy { it.javaClass.simpleName }.eachCount()
        val retryCodes = outcomes.values.filterIsInstance<DeviceOutcome.Retry>().map { it.code }.distinct()
        if (retryCodes.isEmpty()) {
            logger.info { "inbox push sent: deliveryId=$id, attempt=${delivery.attemptCount}, outcomes=$summary" }
        } else {
            logger.warn {
                "inbox push had retryable failures: deliveryId=$id, attempt=${delivery.attemptCount}, " +
                    "outcomes=$summary, codes=$retryCodes"
            }
        }

        // 요청 전체가 연결 실패·429·5xx 로 실패했으면 남은 묶음도 같은 결과가 된다. 보내지 않고 재시도로 넘긴다.
        if (!batch.last && !progress.providerUnavailable) return null
        return settle(delivery, progress, now)
    }

    /**
     * 더 보낼 묶음이 없을 때 기기별 행의 상태를 보고 작업을 끝내거나 재시도를 예약한다. 작업 행을 잠근 트랜잭션 안에서 부른다.
     * 다시 보낼 기기(RETRY_WAITING)가 없으면 끝내고, 있으면 시도 횟수와 유효 시간이 허락할 때만 다음 시도를 예약한다.
     */
    private fun settle(
        delivery: InboxPushDelivery,
        progress: Progress,
        now: Instant,
    ): InboxPushProcessResult {
        val id = delivery.id
        val retryWaiting =
            inboxPushDeliveryPersistencePort.findDevices(id).any { it.status == InboxPushDeviceStatus.RETRY_WAITING }
        if (!retryWaiting) {
            inboxPushDeliveryPersistencePort.finish(id, delivery.claimToken, InboxPushDeliveryStatus.COMPLETED, now)
            return progress.resultWithoutRetry()
        }

        val nextAttemptAt = now.plus(InboxPushPolicy.retryDelayAfter(delivery.attemptCount))
        when {
            delivery.attemptCount >= InboxPushPolicy.MAX_ATTEMPTS -> close(delivery, CloseReason.RETRY_EXHAUSTED, now)
            !nextAttemptAt.isBefore(delivery.validUntil) -> close(delivery, CloseReason.EXPIRED, now)
            else -> inboxPushDeliveryPersistencePort.reschedule(id, delivery.claimToken, nextAttemptAt, now)
        }
        return if (progress.providerUnavailable) {
            InboxPushProcessResult.PROVIDER_UNAVAILABLE
        } else {
            InboxPushProcessResult.SENT
        }
    }

    private fun transition(
        id: InboxPushDeliveryId,
        target: Target,
        to: InboxPushDeviceStatus,
        errorCode: String,
        now: Instant,
    ) {
        inboxPushDeliveryPersistencePort.transitionDevices(
            id = id,
            from = InboxPushDeviceStatus.SENDING,
            to = to,
            errorCode = errorCode,
            now = now,
            tokenHashes = listOf(target.tokenHash),
        )
    }

    /**
     * 선점하는 트랜잭션이 예외로 끝난 작업의 다음 시도 시각을 미룬다. 트랜잭션이 롤백돼 작업은 처리할 시각이 지난 채 그대로라서,
     * 미루지 않으면 복구 주기가 매번 이 작업부터 집어 뒤의 작업이 밀린다. 유효 시간이 지나면 다음 선점에서 만료로 끝난다.
     */
    private fun postponeUnclaimed(id: InboxPushDeliveryId) {
        try {
            transactionTemplate.executeWithoutResult {
                inboxPushDeliveryPersistencePort.postpone(id, clock.instant()) { attemptCount ->
                    InboxPushPolicy.retryDelayAfter(attemptCount + 1)
                }
            }
        } catch (e: RuntimeException) {
            logger.warn { "inbox push could not be postponed: deliveryId=$id, error=${e.javaClass.name}" }
        }
    }

    /**
     * 뒤 묶음을 준비하다 예외가 났을 때 선점을 풀고 다음 시도를 예약한다. 앞 묶음의 결과는 이미 기록돼 있고 SENDING 으로 남은
     * 기기가 없으므로, 다음 선점은 아직 요청하지 않은 기기부터 이어서 보낸다.
     * 여기서는 작업의 시도 횟수를 따지지 않는다. 아직 한 번도 요청하지 않은 기기가 남아 있기 때문이다. 유효 시간이 지나면
     * 다음 선점에서 만료로 끝나고, 그때까지 이미 요청한 기기는 기기별 요청 횟수 상한으로 막는다.
     */
    private fun releaseClaimed(delivery: InboxPushDelivery) {
        try {
            transactionTemplate.executeWithoutResult {
                val now = clock.instant()
                inboxPushDeliveryPersistencePort.reschedule(
                    delivery.id,
                    delivery.claimToken,
                    now.plus(InboxPushPolicy.retryDelayAfter(delivery.attemptCount)),
                    now,
                )
            }
        } catch (e: RuntimeException) {
            val error = e.javaClass.name
            logger.warn { "inbox push claim could not be released: deliveryId=${delivery.id}, error=$error" }
        }
    }

    /** 한 번의 처리 동안 묶음 사이에 이어지는 상태. */
    private class Progress {
        /** 이번 처리에서 요청한 기기. 결과가 재시도 대기여도 같은 처리 안에서는 다시 요청하지 않는다. */
        val attempted = HashSet<String>()

        /** 공급자를 호출하고 결과를 기록한 묶음이 하나라도 있으면 true. */
        var requested = false

        /** 요청 전체가 연결 실패·429·5xx 로 실패한 묶음이 있으면 true. */
        var providerUnavailable = false

        fun resultWithoutRetry(): InboxPushProcessResult =
            if (requested) InboxPushProcessResult.SENT else InboxPushProcessResult.CLOSED
    }

    private sealed interface Step {
        class Finished(
            val result: InboxPushProcessResult,
        ) : Step

        /** @property last 이 묶음 뒤에 보낼 기기가 남지 않았으면 true */
        class Batch(
            val delivery: InboxPushDelivery,
            val targets: List<Target>,
            val last: Boolean,
        ) : Step
    }

    /**
     * 이번에 보낼 기기 하나. 토큰 원문은 전송에만 쓰고 저장하거나 로그에 남기지 않는다.
     *
     * @property registrationId 지금 이 토큰이 등록된 행의 ID. 무효 응답이 왔을 때 같은 등록인지 확인하는 데 쓴다.
     */
    private class Target(
        val tokenHash: String,
        val token: String,
        val registrationId: Long,
    )

    private enum class CloseReason(
        val deliveryStatus: InboxPushDeliveryStatus,
        val deviceStatus: InboxPushDeviceStatus,
        val errorCode: String,
    ) {
        EXPIRED(InboxPushDeliveryStatus.EXPIRED, InboxPushDeviceStatus.EXPIRED, "VALID_UNTIL_PASSED"),
        RECIPIENT_WITHDRAWN(
            InboxPushDeliveryStatus.CANCELLED,
            InboxPushDeviceStatus.CANCELLED,
            "RECIPIENT_WITHDRAWN",
        ),
        SOURCE_INVALID(InboxPushDeliveryStatus.CANCELLED, InboxPushDeviceStatus.CANCELLED, "SOURCE_INVALID"),
        RETRY_EXHAUSTED(InboxPushDeliveryStatus.COMPLETED, InboxPushDeviceStatus.GAVE_UP, "RETRY_EXHAUSTED"),
    }

    private sealed interface DeviceOutcome {
        class Ticketed(
            val ticketId: String,
        ) : DeviceOutcome

        /** @property providerUnavailable 요청 전체가 실패했으면 true. 다른 작업도 같은 결과일 가능성이 높다. */
        class Retry(
            val code: String,
            val providerUnavailable: Boolean,
        ) : DeviceOutcome

        class Uncertain(
            val code: String,
        ) : DeviceOutcome

        class Rejected(
            val code: String,
        ) : DeviceOutcome

        data object TokenInvalid : DeviceOutcome
    }

    companion object {
        private const val RECORD_ATTEMPTS = 3
        private const val ERROR_INTERRUPTED = "INTERRUPTED"
        private const val ERROR_TOKEN_REMOVED = "TOKEN_REMOVED"
        private const val ERROR_CLIENT_FAILURE = "CLIENT_FAILURE"
        private const val ERROR_TICKET_COUNT_MISMATCH = "TICKET_COUNT_MISMATCH"
        private const val ERROR_TICKET_ID_MISSING = "TICKET_ID_MISSING"
        private const val ERROR_TICKET_ID_DUPLICATED = "TICKET_ID_DUPLICATED"
        private const val ERROR_TICKET_ID_TOO_LONG = "TICKET_ID_TOO_LONG"
        private const val ERROR_TICKET_STATUS_UNKNOWN = "TICKET_STATUS_UNKNOWN"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DEVICE_NOT_REGISTERED"
    }
}

/** 발송 작업 한 번의 처리 결과. */
enum class InboxPushProcessResult {
    /** 선점하지 못했다. 다른 실행자가 처리 중이거나 이미 끝났거나 아직 발송 시각이 아니다. */
    NOT_CLAIMED,

    /** 보내지 않고 끝냈다(유효 시간 경과, 수신자 탈퇴·삭제, 원본 무효, 보낼 기기 없음). */
    CLOSED,

    /** 공급자를 호출하고 결과를 기록했다. 일부 기기는 재시도 대기일 수 있다. */
    SENT,

    /** 요청 전체가 연결 실패·429·5xx 로 실패했다. 다른 작업도 같은 결과일 가능성이 높다. */
    PROVIDER_UNAVAILABLE,

    /** 결과를 기록하거나 다음 묶음을 보내려 했지만 선점이 이미 넘어갔다. 남은 묶음은 보내지 않았다. */
    CLAIM_LOST,

    /** 보낼 준비를 하다 예외가 났다. 이번에는 보내지 않았고(뒤 묶음이면 그 묶음부터) 다음 시도 시각을 미뤘다. */
    PREPARE_FAILED,

    /** 결과를 기록하지 못했다. 선점이 만료되면 접수 불명으로 정리된다. */
    RECORD_FAILED,
}
