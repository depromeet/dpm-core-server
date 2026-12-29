package core.application.notification.push.application.service

import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.push.aggregate.InboxPushReceiptCheck
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.port.outbound.InboxPushProviderPort
import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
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
 */
@Service
class InboxPushReceiptChecker(
    private val inboxPushDeliveryPersistencePort: InboxPushDeliveryPersistencePort,
    private val notificationPersistencePort: NotificationPersistencePort,
    private val inboxPushProviderPort: InboxPushProviderPort,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    /** @return 이번에 영수증을 조회한 기기 수 */
    fun checkDue(): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) {
            "Push receipts must be checked outside of a transaction"
        }
        val now = clock.instant()
        val checks =
            transactionTemplate.execute {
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
        transactionTemplate.executeWithoutResult { checks.forEach { record(it, receipts[it.ticketId]) } }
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
                if (closed) removeToken(check)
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
                // 아직 영수증이 없으면 미뤄 둔 다음 확인 시각에 다시 본다. 보관 기간이 지났으면 더 기다리지 않는다.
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

    /** 무효가 된 그 기기의 토큰만 지운다. 접수 뒤에 로그아웃했거나 다른 계정으로 넘어갔다면 지울 것이 없다. */
    private fun removeToken(check: InboxPushReceiptCheck) {
        notificationPersistencePort.findByMemberId(check.recipientId)
            .map { it.token }
            .filter { InboxPushDeviceToken.hash(it) == check.tokenHash }
            .distinct()
            .forEach { notificationPersistencePort.deleteByMemberIdAndToken(check.recipientId, it) }
    }

    companion object {
        private const val ERROR_CLIENT_FAILURE = "CLIENT_FAILURE"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DEVICE_NOT_REGISTERED"
    }
}
