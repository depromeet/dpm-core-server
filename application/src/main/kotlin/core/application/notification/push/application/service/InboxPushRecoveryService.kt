package core.application.notification.push.application.service

import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.vo.InboxPushPolicy
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration

/**
 * 처리할 시각이 된 발송 작업을 찾아 차례로 처리한다. 다음 작업이 대상이다.
 * - 커밋 직후의 즉시 시도가 실행되지 못한 작업(서버 중단, 실행기 포화)
 * - 예약 발송 시각이 된 작업
 * - 재시도 시각이 된 작업
 * - 선점한 실행자가 결과를 남기지 못해 선점이 만료된 작업
 *
 * 작업마다 [InboxPushDeliveryProcessor] 가 DB 에서 다시 선점하므로 즉시 시도나 다른 실행자와 겹쳐도 한 번만 처리된다.
 * 준비 단계에서 예외가 난 작업은 처리기가 다음 시도 시각을 미뤄 두므로, 그런 작업이 쌓여도 대기열 앞을 계속 차지하지 않는다.
 */
@Service
class InboxPushRecoveryService(
    private val inboxPushDeliveryPersistencePort: InboxPushDeliveryPersistencePort,
    private val processor: InboxPushDeliveryProcessor,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    /** @return 이번에 처리를 시도한 작업 수 */
    fun processDue(): Int {
        val startedAt = clock.instant()
        val ids = inboxPushDeliveryPersistencePort.findDueIds(startedAt, InboxPushPolicy.RECOVERY_BATCH_SIZE)
        var attempted = 0
        for (id in ids) {
            if (Duration.between(startedAt, clock.instant()) >= InboxPushPolicy.RECOVERY_TIME_BUDGET) break
            attempted++
            val result =
                try {
                    processor.process(id)
                } catch (e: RuntimeException) {
                    logger.error(e) { "inbox push recovery failed: deliveryId=$id" }
                    continue
                }
            // 공급자가 요청을 받지 못하는 동안에는 남은 작업도 같은 결과가 된다. 시도 횟수만 쓰지 않도록 이번 주기는 멈춘다.
            if (result == InboxPushProcessResult.PROVIDER_UNAVAILABLE) break
        }
        return attempted
    }
}
