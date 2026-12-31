package core.application.notification.push.application.service

import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.push.aggregate.InboxPushReceiptCheck
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.port.outbound.InboxPushProviderPort
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * 공급자가 접수한 기기(TICKETED)의 영수증을 확인해 접수 이후의 결과를 남긴다.
 *
 * 티켓은 공급자가 요청을 받았다는 뜻이고, 영수증은 공급자가 FCM/APNs 에 넘긴 결과다.
 * 영수증이 정상이어도 단말이 알림을 받았다는 보장은 아니다.
 * 영수증 조회는 읽기라서 실패하면 다음 확인 시각에 그대로 다시 한다. 영수증 결과로 푸시를 다시 보내지는 않는다.
 *
 * 발송과 같이 확인할 행을 잡는 짧은 트랜잭션, 트랜잭션 없는 외부 호출, 결과를 남기는 짧은 트랜잭션으로 나눈다.
 * 결과는 기기별 행 하나마다 따로 커밋한다. 한 트랜잭션에서 여러 작업의 기기별 행을 함께 잠그면, 회원 삭제가
 * 외래키 연쇄로 같은 행들을 다른 순서로 잠글 때 서로 기다릴 수 있기 때문이다. 한 행의 기록이 실패해도 나머지는 남고,
 * 실패한 행은 미뤄 둔 다음 확인 시각에 다시 확인한다. 한 트랜잭션 안의 잠금 순서는 기기별 행 → 토큰 행이다.
 */
@Service
class InboxPushReceiptChecker(
    private val inboxPushDeliveryPersistencePort: InboxPushDeliveryPersistencePort,
    notificationPersistencePort: NotificationPersistencePort,
    private val inboxPushProviderPort: InboxPushProviderPort,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    private val invalidTokenRemover = InboxPushInvalidTokenRemover(notificationPersistencePort)

    /**
     * 확인할 행을 잡는 단계 전용. READ COMMITTED 로 연다.
     * 잡는 조회는 (상태, 확인 시각) 인덱스 범위를 잠금 읽기로 훑고, 이어서 그 확인 시각을 뒤로 미룬다.
     * 기본 격리 수준(REPEATABLE READ)에서는 범위 조회가 인덱스 틈까지 잠그기 때문에, 동시에 잡는 두 트랜잭션이
     * 서로의 틈 잠금에 막혀 교착이 난다(잠긴 행을 건너뛰어도 틈 잠금은 겹쳐 잡힌다). READ COMMITTED 는 행만 잠근다.
     * 결과를 남기는 트랜잭션은 기기별 행 하나를 키로 바꾸는 것이라 기본 격리 수준 그대로 둔다.
     */
    private val claimTransaction =
        TransactionTemplate(requireNotNull(transactionTemplate.transactionManager), transactionTemplate).apply {
            isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
        }

    /** @return 이번에 영수증을 조회한 기기 수 */
    fun checkDue(): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) {
            "Push receipts must be checked outside of a transaction"
        }
        val now = clock.instant()
        val checks =
            claimTransaction.execute {
                inboxPushDeliveryPersistencePort.claimReceiptChecks(
                    now = now,
                    nextCheckAt = now.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL),
                    limit = InboxPushPolicy.RECEIPT_BATCH_SIZE,
                )
            }.orEmpty()
        if (checks.isEmpty()) return 0

        val result =
            try {
                inboxPushProviderPort.fetchReceipts(checks.map { it.ticketId })
            } catch (e: RuntimeException) {
                logger.warn { "inbox push receipt lookup failed: error=${e.javaClass.name}" }
                InboxPushReceiptResult.Failed(ERROR_CLIENT_FAILURE)
            }
        val receipts =
            when (result) {
                is InboxPushReceiptResult.Responded -> result.receipts
                is InboxPushReceiptResult.Failed -> {
                    logger.warn { "inbox push receipts unavailable: reason=${result.reason}, devices=${checks.size}" }
                    emptyMap()
                }
            }
        var failed = 0
        checks.forEach { check ->
            try {
                transactionTemplate.executeWithoutResult { record(check, receipts[check.ticketId]) }
            } catch (e: RuntimeException) {
                failed++
                val error = e.javaClass.name
                logger.warn { "inbox push receipt could not be recorded: deviceRowId=${check.deviceId}, error=$error" }
            }
        }
        if (failed > 0) logger.warn { "inbox push receipts left for the next check: devices=$failed" }
        return checks.size
    }

    private fun record(
        check: InboxPushReceiptCheck,
        receipt: InboxPushReceipt?,
    ) {
        val now = clock.instant()
        when (receipt) {
            InboxPushReceipt.Accepted ->
                inboxPushDeliveryPersistencePort.closeReceiptCheck(
                    check.deviceId,
                    InboxPushDeviceStatus.PROVIDER_ACCEPTED,
                    null,
                    now,
                )
            InboxPushReceipt.DeviceNotRegistered -> {
                val closed =
                    inboxPushDeliveryPersistencePort.closeReceiptCheck(
                        check.deviceId,
                        InboxPushDeviceStatus.TOKEN_INVALID,
                        ERROR_DEVICE_NOT_REGISTERED,
                        now,
                    )
                // 접수 뒤에 로그아웃했거나 다른 계정으로 넘어갔다면 지울 것이 없고,
                // 같은 토큰을 다시 등록했다면 그 등록은 요청 뒤에 만든 것이라 남긴다.
                if (closed) invalidTokenRemover.remove(check.recipientId, check.tokenRegistrationId)
            }
            is InboxPushReceipt.Failed -> {
                inboxPushDeliveryPersistencePort.closeReceiptCheck(
                    check.deviceId,
                    InboxPushDeviceStatus.PROVIDER_REJECTED,
                    receipt.code,
                    now,
                )
                logger.warn { "inbox push rejected by provider: deviceRowId=${check.deviceId}, code=${receipt.code}" }
            }
            null ->
                // 아직 영수증이 없으면(알 수 없는 상태 값으로 온 경우 포함) 미뤄 둔 다음 확인 시각에 다시 본다.
                // 보관 기간이 지났으면 더 기다리지 않는다.
                if (!now.isBefore(check.ticketedAt.plus(InboxPushPolicy.RECEIPT_RETENTION))) {
                    inboxPushDeliveryPersistencePort.closeReceiptCheck(
                        check.deviceId,
                        InboxPushDeviceStatus.RECEIPT_MISSING,
                        null,
                        now,
                    )
                }
        }
    }

    companion object {
        private const val ERROR_CLIENT_FAILURE = "CLIENT_FAILURE"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DEVICE_NOT_REGISTERED"
    }
}
