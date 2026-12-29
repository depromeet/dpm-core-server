package core.application.coffeeChat.request.domain

import core.domain.coffeeChat.request.service.CoffeeChatAppointmentDDayRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.OffsetDateTime

/** 확정 약속의 D-day: 한국 시간 날짜 기준으로 오늘부터 약속일까지 남은 일수. 약속이 오늘이면 0 이다. */
class CoffeeChatAppointmentDDayRuleTest {
    @Test
    fun `약속이 한국 시간으로 오늘이면 0 이고 남은 시간의 길이와 무관하다`() {
        // 한국 시간 12월 30일 00:00:00 ~ 23:59:59.999999
        val dayStart = kst("2026-12-30T00:00:00+09:00")
        val dayEnd = kst("2026-12-30T23:59:59.999999+09:00")

        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt = dayEnd, now = dayStart)).isZero()
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt = dayEnd, now = dayEnd.minusNanos(1_000))).isZero()
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt = dayStart.plusNanos(1_000), now = dayStart)).isZero()
    }

    @Test
    fun `한국 시간 자정을 넘기면 하루가 줄어든다`() {
        val startAt = kst("2027-01-04T19:00:00+09:00")

        // 약속 전날 자정 직전과 직후, 약속 당일 자정 직전과 직후
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt, kst("2027-01-02T23:59:59.999999+09:00"))).isEqualTo(2)
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt, kst("2027-01-03T00:00:00+09:00"))).isEqualTo(1)
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt, kst("2027-01-03T23:59:59.999999+09:00"))).isEqualTo(1)
        assertThat(CoffeeChatAppointmentDDayRule.dDay(startAt, kst("2027-01-04T00:00:00+09:00"))).isZero()
    }

    @Test
    fun `약속이 한국 시간 자정 근처이면 그 시각이 속한 날짜로 센다`() {
        val now = kst("2026-12-29T12:00:00+09:00")

        // 자정 직전은 그날, 자정은 다음 날이다. 두 약속은 1마이크로초 차이지만 D-day 는 하루 차이다.
        assertThat(CoffeeChatAppointmentDDayRule.dDay(kst("2026-12-30T23:59:59.999999+09:00"), now)).isEqualTo(1)
        assertThat(CoffeeChatAppointmentDDayRule.dDay(kst("2026-12-31T00:00:00+09:00"), now)).isEqualTo(2)
        // 남은 시간이 24시간이 안 돼도 날짜가 바뀌면 1, 48시간에 가까워도 다음 날이면 1 이다.
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = kst("2026-12-30T00:00:00+09:00"),
                now = kst("2026-12-29T23:59:59.999999+09:00"),
            ),
        ).isEqualTo(1)
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = kst("2026-12-30T23:59:00+09:00"),
                now = kst("2026-12-29T00:00:01+09:00"),
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `UTC 날짜가 아니라 한국 시간 날짜로 센다`() {
        // UTC 로는 29일과 30일이지만 한국 시간으로는 둘 다 30일이다.
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = Instant.parse("2026-12-30T10:00:00Z"),
                now = Instant.parse("2026-12-29T20:00:00Z"),
            ),
        ).isZero()
        // UTC 로는 둘 다 29일이지만 한국 시간으로는 29일과 30일이다.
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = Instant.parse("2026-12-29T16:00:00Z"),
                now = Instant.parse("2026-12-29T03:00:00Z"),
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `달과 해가 바뀌어도 날짜 차이로 센다`() {
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = kst("2027-01-01T00:00:00+09:00"),
                now = kst("2026-12-31T23:59:59+09:00"),
            ),
        ).isEqualTo(1)
        assertThat(
            CoffeeChatAppointmentDDayRule.dDay(
                startAt = kst("2027-03-01T10:00:00+09:00"),
                now = kst("2027-02-01T10:00:00+09:00"),
            ),
        ).isEqualTo(28)
    }

    private fun kst(text: String): Instant = OffsetDateTime.parse(text).toInstant()
}
