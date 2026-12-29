package core.application.coffeeChat.request.domain

import core.domain.coffeeChat.request.service.CoffeeChatAppointmentConflictRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class CoffeeChatAppointmentConflictRuleTest {
    private val startAt = Instant.parse("2027-01-04T10:00:00Z")

    @Test
    fun `시작 시각이 같은 확정 약속이 있으면 충돌이다`() {
        assertThat(CoffeeChatAppointmentConflictRule.conflicts(startAt, listOf(startAt))).isTrue()
        assertThat(CoffeeChatAppointmentConflictRule.conflicts(startAt, listOf(startAt.plusSeconds(3600), startAt))).isTrue()
    }

    @Test
    fun `소요 시간이 정해지지 않아 시작 시각이 다르면 가까워도 충돌로 보지 않는다`() {
        val near = listOf(startAt.minusSeconds(1800), startAt.plusSeconds(1800), startAt.plusNanos(1_000))

        assertThat(CoffeeChatAppointmentConflictRule.conflicts(startAt, near)).isFalse()
        assertThat(CoffeeChatAppointmentConflictRule.conflicts(startAt, emptyList())).isFalse()
    }

    @Test
    fun `읽을 범위는 시작 시각 한 점이다`() {
        val range = CoffeeChatAppointmentConflictRule.searchRange(startAt)

        assertThat(range.start).isEqualTo(startAt)
        assertThat(range.endInclusive).isEqualTo(startAt)
    }
}
