package core.application.notification.push.application.scheduler

import core.application.notification.push.application.service.InboxPushReceiptChecker
import core.application.notification.push.application.service.InboxPushRecoveryService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 알림함 푸시의 복구 주기와 영수증 확인 주기.
 *
 * 외부 호출이 있어 트랜잭션을 걸지 않는다. 작업 선점은 건별 조건부 UPDATE 라서 커밋 직후의 즉시 시도나
 * 다른 인스턴스와 겹쳐도 한 작업을 두 번 보내지 않는다. 별도 분산 잠금은 쓰지 않는다.
 *
 * 복구 주기는 기본 1분이다. 예약 발송과 재시도가 이 주기에 맞춰 나가므로 실제 발송은 정해진 시각보다
 * 최대 한 주기 늦을 수 있다. 처리할 작업이 없을 때는 인덱스 조회 한 번으로 끝난다.
 * 영수증은 접수 15분 뒤부터 확인하면 되므로 5분 주기로 본다.
 */
@Component
class InboxPushScheduler(
    private val recoveryService: InboxPushRecoveryService,
    private val receiptChecker: InboxPushReceiptChecker,
) {
    private val logger = KotlinLogging.logger { }

    @Scheduled(
        fixedDelayString = "\${notification.inbox-push.recovery-interval-ms:$RECOVERY_INTERVAL_MS}",
        initialDelayString = "\${notification.inbox-push.recovery-interval-ms:$RECOVERY_INTERVAL_MS}",
    )
    fun recoverDueDeliveries() {
        val attempted = recoveryService.processDue()
        if (attempted > 0) {
            logger.info { "inbox push deliveries processed by recovery: count=$attempted" }
        }
    }

    @Scheduled(
        fixedDelayString = "\${notification.inbox-push.receipt-interval-ms:$RECEIPT_INTERVAL_MS}",
        initialDelayString = "\${notification.inbox-push.receipt-interval-ms:$RECEIPT_INTERVAL_MS}",
    )
    fun checkReceipts() {
        val checked = receiptChecker.checkDue()
        if (checked > 0) {
            logger.info { "inbox push receipts checked: count=$checked" }
        }
    }

    companion object {
        private const val RECOVERY_INTERVAL_MS = 60_000L
        private const val RECEIPT_INTERVAL_MS = 300_000L
    }
}
