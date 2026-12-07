package core.application.notification.application.event

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.TeamNudgeService
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock

/**
 * 롤링페이퍼 팀 격려 푸시(#773). 작성 커밋 후 비동기로, 이벤트 기간(OPEN) 안에서만 판정한다.
 * 판정·발송은 [TeamNudgeService] 가 하고, 리스너는 기간 가드 + 예외 격리만 담당한다.
 * 리스너 안 예외는 밖으로 내보내지 않고 rollingPaperId 와 함께 로그만 남긴다(작성 결과에 영향 없음).
 */
@Component
class RollingPaperTeamNudgeListener(
    private val teamNudgeService: TeamNudgeService,
    private val eventProperties: RollingPaperEventProperties,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onWritten(event: RollingPaperWrittenEvent) {
        try {
            if (!eventProperties.period.isOpenAt(clock.instant())) return // 이벤트 기간 밖
            teamNudgeService.handleWritten(event)
        } catch (e: Exception) {
            logger.warn("team nudge push 실패: rollingPaperId={}", event.rollingPaperId, e)
        }
    }
}
