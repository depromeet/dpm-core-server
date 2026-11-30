package core.domain.rollingPaper.vo

import core.domain.rollingPaper.enums.RollingPaperEventStatus
import java.time.Instant

/**
 * 롤링페이퍼 이벤트 기간. 기동 시점에 start < end 를 검증한다.
 * 기간 값은 아직 미정이라 설정값으로 주입하고, 추후 확정되면 교체한다.
 */
class RollingPaperPeriod(
    val startAt: Instant,
    val endAt: Instant,
) {
    init {
        require(startAt.isBefore(endAt)) { "이벤트 시작 시각은 종료 시각보다 앞서야 합니다. start=$startAt, end=$endAt" }
    }

    fun statusAt(now: Instant): RollingPaperEventStatus =
        when {
            now.isBefore(startAt) -> RollingPaperEventStatus.BEFORE
            now.isBefore(endAt) -> RollingPaperEventStatus.OPEN
            else -> RollingPaperEventStatus.CLOSED
        }

    /** 작성 가능 기간(OPEN)인지 */
    fun isOpenAt(now: Instant): Boolean = statusAt(now) == RollingPaperEventStatus.OPEN
}
