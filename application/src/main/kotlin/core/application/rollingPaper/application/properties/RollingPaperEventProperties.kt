package core.application.rollingPaper.application.properties

import core.domain.rollingPaper.vo.RollingPaperPeriod
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.OffsetDateTime

/**
 * 롤링페이퍼 이벤트 기간 설정값. 코드가 아니라 환경변수로 주입한다.
 * 확정 기간은 KST 2026-12-14 ~ 2026-12-31 이며 [start, end) 구간이라 prod 는
 * `ROLLING_PAPER_EVENT_START_AT=2026-12-14T00:00:00+09:00`,
 * `ROLLING_PAPER_EVENT_END_AT=2027-01-01T00:00:00+09:00` 로 주입한다(12/31 하루 전체 포함).
 * [startAt]·[endAt] 은 오프셋 포함 ISO-8601 로 받는다.
 * 기동 시 [period] 를 만들며 start < end 를 검증한다(RollingPaperPeriod.init). 잘못된 값이면 기동에 실패한다.
 */
@ConfigurationProperties(prefix = "rolling-paper.event")
data class RollingPaperEventProperties(
    val startAt: OffsetDateTime,
    val endAt: OffsetDateTime,
) {
    val period: RollingPaperPeriod = RollingPaperPeriod(startAt.toInstant(), endAt.toInstant())
}
