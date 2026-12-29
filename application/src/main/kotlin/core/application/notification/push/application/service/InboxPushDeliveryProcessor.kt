package core.application.notification.push.application.service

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
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.UUID

/**
 * 발송 작업 하나를 처리한다. 커밋 직후의 즉시 시도와 복구 주기, 예약 발송이 모두 이 경로를 쓴다.
 *
 * 세 단계로 나뉜다.
 * 1. 선점(짧은 트랜잭션): 조건부 UPDATE 로 작업을 선점하고, 유효 시간·원본 상태·기기 소유자를 다시 확인한 뒤
 *    이번에 보낼 기기를 SENDING 으로 남기고 커밋한다.
 * 2. 전송(트랜잭션 없음): DB 잠금과 연결을 쥐지 않은 채 공급자를 호출한다. 요청은 한 번만 보낸다.
 * 3. 기록(짧은 트랜잭션): 선점이 그대로인지 확인하고 기기별 결과를 남긴 뒤 작업을 끝내거나 재시도를 예약한다.
 *
 * 보장하는 것
 * - 한 작업은 한 번에 한 실행자만 처리한다(선점은 DB 의 행 잠금과 조건부 UPDATE 로 정한다).
 * - 접수됐거나(TICKETED 이후) 접수 여부를 모르는(UNCERTAIN) 기기에는 같은 작업으로 다시 보내지 않는다.
 *   다시 보내는 것은 공급자가 받지 않은 것이 분명한 기기(RETRY_WAITING)뿐이고, 횟수와 유효 시간으로 제한한다.
 * - 커밋된 작업은 서버가 중단돼도 DB 에 남아 복구 주기가 이어서 처리한다.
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
    private val inboxPushProviderPort: InboxPushProviderPort,
    guards: List<InboxPushSendGuard>,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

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
        val preparation = requireNotNull(transactionTemplate.execute { prepare(id, claimToken) })
        val ready =
            when (preparation) {
                Preparation.NotClaimed -> return InboxPushProcessResult.NOT_CLAIMED
                Preparation.Closed -> return InboxPushProcessResult.CLOSED
                is Preparation.Ready -> preparation
            }
        val outcomes = send(ready)
        return record(ready, outcomes)
    }

    private fun prepare(
        id: InboxPushDeliveryId,
        claimToken: String,
    ): Preparation {
        val now = clock.instant()
        val delivery =
            inboxPushDeliveryPersistencePort.claim(id, claimToken, now, now.plus(InboxPushPolicy.CLAIM_LEASE))
                ?: return Preparation.NotClaimed

        // 이전 선점이 응답을 기록하지 못하고 끝났다면 요청이 나갔는지 알 수 없다. 다시 보내지 않고 접수 불명으로 남긴다.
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

        if (!now.isBefore(delivery.validUntil)) {
            close(delivery, InboxPushDeliveryStatus.EXPIRED, InboxPushDeviceStatus.EXPIRED, ERROR_VALID_UNTIL_PASSED)
            return Preparation.Closed
        }
        val guard = sendGuards[delivery.area]
        if (guard != null && !guard.canSend(delivery.recipientId, delivery.type, delivery.target)) {
            close(delivery, InboxPushDeliveryStatus.CANCELLED, InboxPushDeviceStatus.CANCELLED, ERROR_SOURCE_INVALID)
            return Preparation.Closed
        }

        // 지금 이 회원에게만 등록된 토큰. 로그아웃했거나 다른 계정으로 넘어간 기기는 여기서 빠진다.
        val currentTokens =
            notificationPersistencePort.findTokensForRecipients(listOf(delivery.recipientId))
                .associateBy(InboxPushDeviceToken::hash)
        val devices = inboxPushDeliveryPersistencePort.findDevices(id).associateBy { it.tokenHash }

        val removed =
            devices.values
                .filter { it.status == InboxPushDeviceStatus.RETRY_WAITING && it.tokenHash !in currentTokens }
                .map { it.tokenHash }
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

        // 아직 보낸 적이 없거나 공급자가 받지 않은 기기만 보낸다. 접수됐거나 접수 여부를 모르는 기기는 건너뛴다.
        val targets =
            currentTokens
                .filter { (hash, _) -> devices[hash]?.let { it.status == InboxPushDeviceStatus.RETRY_WAITING } ?: true }
                .map { (hash, token) -> Target(tokenHash = hash, token = token) }
        if (targets.isEmpty()) {
            inboxPushDeliveryPersistencePort.finish(id, claimToken, InboxPushDeliveryStatus.COMPLETED, now)
            return Preparation.Closed
        }
        inboxPushDeliveryPersistencePort.markSending(id, targets.map { it.tokenHash }, now)
        return Preparation.Ready(delivery, targets)
    }

    private fun close(
        delivery: InboxPushDelivery,
        deliveryStatus: InboxPushDeliveryStatus,
        deviceStatus: InboxPushDeviceStatus,
        errorCode: String,
    ) {
        val now = clock.instant()
        inboxPushDeliveryPersistencePort.transitionDevices(
            id = delivery.id,
            from = InboxPushDeviceStatus.RETRY_WAITING,
            to = deviceStatus,
            errorCode = errorCode,
            now = now,
        )
        inboxPushDeliveryPersistencePort.finish(delivery.id, delivery.claimToken, deliveryStatus, now)
        logger.info { "inbox push closed without sending: deliveryId=${delivery.id}, status=$deliveryStatus" }
    }

    private fun send(ready: Preparation.Ready): Map<Target, DeviceOutcome> {
        val delivery = ready.delivery
        val data =
            mapOf(
                "type" to delivery.type,
                "area" to delivery.area.name,
                "inboxNotificationId" to delivery.inboxNotificationId.value,
                "targetType" to delivery.target.type,
                "targetId" to delivery.target.id,
            )
        val outcomes = LinkedHashMap<Target, DeviceOutcome>()
        ready.targets.chunked(InboxPushPolicy.SEND_BATCH_SIZE).forEach { chunk ->
            val messages =
                chunk.map { target ->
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
            chunk.forEachIndexed { index, target -> outcomes[target] = outcomeOf(result, index, chunk.size) }
        }
        return outcomes
    }

    private fun outcomeOf(
        result: InboxPushSendResult,
        index: Int,
        requested: Int,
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
                        is InboxPushTicket.Accepted -> DeviceOutcome.Ticketed(ticket.ticketId)
                        InboxPushTicket.DeviceNotRegistered -> DeviceOutcome.TokenInvalid
                        is InboxPushTicket.Throttled -> DeviceOutcome.Retry(ticket.code, providerUnavailable = false)
                        is InboxPushTicket.Rejected -> DeviceOutcome.Rejected(ticket.code)
                    }
                }
        }

    /**
     * 결과 기록은 전송이 끝난 뒤라 실패하면 그 결과를 잃는다. 교착 같은 일시 오류에 대비해 몇 번 다시 시도한다.
     * 끝내 기록하지 못하면 기기는 SENDING 으로 남고, 선점이 만료된 뒤 접수 불명으로 정리된다.
     */
    private fun record(
        ready: Preparation.Ready,
        outcomes: Map<Target, DeviceOutcome>,
    ): InboxPushProcessResult {
        var lastFailure: RuntimeException? = null
        repeat(RECORD_ATTEMPTS) {
            try {
                return requireNotNull(transactionTemplate.execute { recordOutcomes(ready.delivery, outcomes) })
            } catch (e: RuntimeException) {
                lastFailure = e
            }
        }
        logger.error(lastFailure) { "inbox push result could not be recorded: deliveryId=${ready.delivery.id}" }
        return InboxPushProcessResult.RECORD_FAILED
    }

    private fun recordOutcomes(
        delivery: InboxPushDelivery,
        outcomes: Map<Target, DeviceOutcome>,
    ): InboxPushProcessResult {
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
                        receiptCheckAfter =
                            outcome.ticketId?.let {
                                now.plus(
                                    InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY,
                                )
                            },
                    )
                is DeviceOutcome.Retry -> transition(id, target, InboxPushDeviceStatus.RETRY_WAITING, outcome.code)
                is DeviceOutcome.Uncertain -> transition(id, target, InboxPushDeviceStatus.UNCERTAIN, outcome.code)
                is DeviceOutcome.Rejected -> transition(id, target, InboxPushDeviceStatus.REJECTED, outcome.code)
                DeviceOutcome.TokenInvalid -> {
                    transition(id, target, InboxPushDeviceStatus.TOKEN_INVALID, ERROR_DEVICE_NOT_REGISTERED)
                    // 무효가 된 그 기기만 뺀다. 이 회원의 다른 기기와 같은 토큰을 쓰는 다른 회원의 행은 건드리지 않는다.
                    notificationPersistencePort.deleteByMemberIdAndToken(delivery.recipientId, target.token)
                }
            }
        }

        val retries = outcomes.values.filterIsInstance<DeviceOutcome.Retry>()
        val providerUnavailable = retries.any { it.providerUnavailable }
        val summary = outcomes.values.groupingBy { it.javaClass.simpleName }.eachCount()
        if (retries.isEmpty()) {
            inboxPushDeliveryPersistencePort.finish(id, delivery.claimToken, InboxPushDeliveryStatus.COMPLETED, now)
            logger.info { "inbox push sent: deliveryId=$id, attempt=${delivery.attemptCount}, outcomes=$summary" }
            return InboxPushProcessResult.SENT
        }

        val nextAttemptAt = now.plus(InboxPushPolicy.retryDelayAfter(delivery.attemptCount))
        when {
            delivery.attemptCount >= InboxPushPolicy.MAX_ATTEMPTS -> {
                giveUp(
                    delivery,
                    InboxPushDeliveryStatus.COMPLETED,
                    InboxPushDeviceStatus.GAVE_UP,
                    ERROR_RETRY_EXHAUSTED,
                )
            }
            !nextAttemptAt.isBefore(delivery.validUntil) -> {
                giveUp(
                    delivery,
                    InboxPushDeliveryStatus.EXPIRED,
                    InboxPushDeviceStatus.EXPIRED,
                    ERROR_VALID_UNTIL_PASSED,
                )
            }
            else -> inboxPushDeliveryPersistencePort.reschedule(id, delivery.claimToken, nextAttemptAt, now)
        }
        logger.warn {
            "inbox push had retryable failures: deliveryId=$id, attempt=${delivery.attemptCount}, outcomes=$summary, " +
                "codes=${retries.map { it.code }.distinct()}"
        }
        return if (providerUnavailable) InboxPushProcessResult.PROVIDER_UNAVAILABLE else InboxPushProcessResult.SENT
    }

    private fun giveUp(
        delivery: InboxPushDelivery,
        deliveryStatus: InboxPushDeliveryStatus,
        deviceStatus: InboxPushDeviceStatus,
        errorCode: String,
    ) {
        val now = clock.instant()
        inboxPushDeliveryPersistencePort.transitionDevices(
            id = delivery.id,
            from = InboxPushDeviceStatus.RETRY_WAITING,
            to = deviceStatus,
            errorCode = errorCode,
            now = now,
        )
        inboxPushDeliveryPersistencePort.finish(delivery.id, delivery.claimToken, deliveryStatus, now)
    }

    private fun transition(
        id: InboxPushDeliveryId,
        target: Target,
        to: InboxPushDeviceStatus,
        errorCode: String,
    ) {
        inboxPushDeliveryPersistencePort.transitionDevices(
            id = id,
            from = InboxPushDeviceStatus.SENDING,
            to = to,
            errorCode = errorCode,
            now = clock.instant(),
            tokenHashes = listOf(target.tokenHash),
        )
    }

    private sealed interface Preparation {
        data object NotClaimed : Preparation

        data object Closed : Preparation

        class Ready(
            val delivery: InboxPushDelivery,
            val targets: List<Target>,
        ) : Preparation
    }

    /** 이번에 보낼 기기 하나. 토큰 원문은 전송에만 쓰고 저장하거나 로그에 남기지 않는다. */
    private class Target(
        val tokenHash: String,
        val token: String,
    )

    private sealed interface DeviceOutcome {
        class Ticketed(
            val ticketId: String?,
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
        private const val ERROR_VALID_UNTIL_PASSED = "VALID_UNTIL_PASSED"
        private const val ERROR_SOURCE_INVALID = "SOURCE_INVALID"
        private const val ERROR_TOKEN_REMOVED = "TOKEN_REMOVED"
        private const val ERROR_CLIENT_FAILURE = "CLIENT_FAILURE"
        private const val ERROR_TICKET_COUNT_MISMATCH = "TICKET_COUNT_MISMATCH"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DEVICE_NOT_REGISTERED"
        private const val ERROR_RETRY_EXHAUSTED = "RETRY_EXHAUSTED"
    }
}

/** 발송 작업 한 번의 처리 결과. */
enum class InboxPushProcessResult {
    /** 선점하지 못했다. 다른 실행자가 처리 중이거나 이미 끝났거나 아직 발송 시각이 아니다. */
    NOT_CLAIMED,

    /** 보내지 않고 끝냈다(유효 시간 경과, 원본 무효, 보낼 기기 없음). */
    CLOSED,

    /** 공급자를 호출하고 결과를 기록했다. 일부 기기는 재시도 대기일 수 있다. */
    SENT,

    /** 요청 전체가 연결 실패·429·5xx 로 실패했다. 다른 작업도 같은 결과일 가능성이 높다. */
    PROVIDER_UNAVAILABLE,

    /** 결과를 기록하려 했지만 선점이 이미 넘어갔다. */
    CLAIM_LOST,

    /** 결과를 기록하지 못했다. 선점이 만료되면 접수 불명으로 정리된다. */
    RECORD_FAILED,
}
