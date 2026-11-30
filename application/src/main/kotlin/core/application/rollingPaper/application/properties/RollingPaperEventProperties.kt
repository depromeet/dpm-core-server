package core.application.rollingPaper.application.properties

import core.domain.rollingPaper.vo.RollingPaperPeriod
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.OffsetDateTime

/**
 * 롤링페이퍼 이벤트 기간 설정값. 기간은 아직 미정이라 설정값으로 주입하고, 확정되면 교체한다.
 * [startAt]·[endAt] 은 오프셋 포함 ISO-8601(예: `2026-12-20T00:00:00+09:00`)로 받는다.
 * 기동 시 [period] 를 만들며 start < end 를 검증한다(RollingPaperPeriod.init). 잘못된 값이면 기동에 실패한다.
 */
@ConfigurationProperties(prefix = "rolling-paper.event")
data class RollingPaperEventProperties(
    val startAt: OffsetDateTime,
    val endAt: OffsetDateTime,
) {
    val period: RollingPaperPeriod = RollingPaperPeriod(startAt.toInstant(), endAt.toInstant())
}
