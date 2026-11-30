package core.application.rollingPaper.application.service

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.rollingPaper.enums.RollingPaperEventStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperQueryServiceTest {
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val properties =
        RollingPaperEventProperties(
            OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
            OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
        )

    private fun service(now: Instant) = RollingPaperQueryService(properties, MutableClock(now))

    @Test
    fun `이벤트 상태를 시작 직전·시작 정각·종료 직전·종료 정각 경계로 계산한다`() {
        // [start, end) : 시작 정각은 OPEN, 종료 정각은 CLOSED
        assertThat(service(start.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.BEFORE)
        assertThat(service(start).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end.minusNanos(1)).getEvent().status).isEqualTo(RollingPaperEventStatus.OPEN)
        assertThat(service(end).getEvent().status).isEqualTo(RollingPaperEventStatus.CLOSED)
    }

    @Test
    fun `startAt endAt 은 기간 값이고 serverNow 는 요청 시점 서버 시각과 같다`() {
        val now = Instant.parse("2026-12-22T10:00:00Z")

        val response = service(now).getEvent()

        assertThat(response.startAt).isEqualTo(start)
        assertThat(response.endAt).isEqualTo(end)
        assertThat(response.serverNow).isEqualTo(now)
    }
}
