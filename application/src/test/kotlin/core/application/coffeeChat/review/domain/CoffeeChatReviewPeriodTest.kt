package core.application.coffeeChat.review.domain

import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatReviewPeriodTest {
    @Test
    fun `작성 기간은 약속 다음 날 0시 KST 부터 KST 달력으로 이틀이다`() {
        // 2027-01-04(월) 19:00 KST
        val period = CoffeeChatReviewPeriod.of(kst("2027-01-04T19:00:00"))

        assertThat(period.opensAt).isEqualTo(kst("2027-01-05T00:00:00"))
        assertThat(period.closesAt).isEqualTo(kst("2027-01-07T00:00:00"))
        assertThat(Duration.between(period.opensAt, period.closesAt)).isEqualTo(Duration.ofHours(48))
    }

    @Test
    fun `다음 날 0시 KST 정각부터 쓸 수 있고 그 직전 마이크로초에는 쓸 수 없다`() {
        val period = CoffeeChatReviewPeriod.of(kst("2027-01-04T19:00:00"))
        val opensAt = kst("2027-01-05T00:00:00")
        val justBefore = opensAt.minus(1, ChronoUnit.MICROS)

        assertThat(period.isOpenAt(opensAt)).isTrue()
        assertThat(period.hasNotOpenedAt(opensAt)).isFalse()
        assertThat(period.isOpenAt(justBefore)).isFalse()
        assertThat(period.hasNotOpenedAt(justBefore)).isTrue()
        assertThat(period.hasClosedAt(justBefore)).isFalse()
    }

    @Test
    fun `사흘째 0시 KST 정각부터는 쓸 수 없고 그 직전 마이크로초까지 쓸 수 있다`() {
        val period = CoffeeChatReviewPeriod.of(kst("2027-01-04T19:00:00"))
        val closesAt = kst("2027-01-07T00:00:00")
        val justBefore = closesAt.minus(1, ChronoUnit.MICROS)

        assertThat(period.isOpenAt(justBefore)).isTrue()
        assertThat(period.hasClosedAt(justBefore)).isFalse()
        assertThat(period.isOpenAt(closesAt)).isFalse()
        assertThat(period.hasClosedAt(closesAt)).isTrue()
        assertThat(period.hasNotOpenedAt(closesAt)).isFalse()
    }

    @Test
    fun `약속 당일과 약속 시각에는 아직 쓸 수 없다`() {
        val meetingAt = kst("2027-01-04T19:00:00")
        val period = CoffeeChatReviewPeriod.of(meetingAt)

        listOf(meetingAt, meetingAt.plusSeconds(3600), kst("2027-01-04T23:59:59")).forEach { now ->
            assertThat(period.hasNotOpenedAt(now)).describedAs(now.toString()).isTrue()
            assertThat(period.isOpenAt(now)).describedAs(now.toString()).isFalse()
        }
    }

    @Test
    fun `같은 KST 날짜의 약속은 시각이 달라도 기간이 같다`() {
        val morning = CoffeeChatReviewPeriod.of(kst("2027-01-04T00:00:00"))
        val night = CoffeeChatReviewPeriod.of(kst("2027-01-04T23:30:00"))
        val lastMicro = CoffeeChatReviewPeriod.of(kst("2027-01-05T00:00:00").minus(1, ChronoUnit.MICROS))

        listOf(morning, night, lastMicro).forEach { period ->
            assertThat(period.opensAt).isEqualTo(kst("2027-01-05T00:00:00"))
            assertThat(period.closesAt).isEqualTo(kst("2027-01-07T00:00:00"))
        }
    }

    @Test
    fun `자정을 넘긴 약속은 KST 날짜가 달라 기간도 하루 뒤다`() {
        // 23:30 KST 약속은 30분 뒤부터 쓸 수 있고, 30분 늦은 00:00 KST 약속은 하루를 더 기다린다.
        val beforeMidnight = CoffeeChatReviewPeriod.of(kst("2027-01-04T23:30:00"))
        val atMidnight = CoffeeChatReviewPeriod.of(kst("2027-01-05T00:00:00"))
        val afterMidnight = CoffeeChatReviewPeriod.of(kst("2027-01-05T00:30:00"))

        assertThat(beforeMidnight.opensAt).isEqualTo(kst("2027-01-05T00:00:00"))
        listOf(atMidnight, afterMidnight).forEach { period ->
            assertThat(period.opensAt).isEqualTo(kst("2027-01-06T00:00:00"))
            assertThat(period.closesAt).isEqualTo(kst("2027-01-08T00:00:00"))
        }
        // 자정 정각의 약속은 그 순간에 쓸 수 없다(전날 약속의 기간이 시작되는 순간이지만 이 약속의 날짜는 새 날이다).
        assertThat(atMidnight.isOpenAt(kst("2027-01-05T00:00:00"))).isFalse()
        assertThat(beforeMidnight.isOpenAt(kst("2027-01-05T00:00:00"))).isTrue()
    }

    @Test
    fun `날짜는 UTC 가 아니라 KST 로 센다`() {
        // 2027-01-04 08:00 KST 는 UTC 로 전날(01-03) 23:00 이다. UTC 날짜로 세면 기간이 하루 앞당겨진다.
        val period = CoffeeChatReviewPeriod.of(Instant.parse("2027-01-03T23:00:00Z"))

        assertThat(period.opensAt).isEqualTo(Instant.parse("2027-01-04T15:00:00Z"))
        assertThat(period.closesAt).isEqualTo(Instant.parse("2027-01-06T15:00:00Z"))
    }

    @Test
    fun `월말과 연말의 약속도 달력 날짜로 넘어간다`() {
        val period = CoffeeChatReviewPeriod.of(kst("2026-12-31T19:00:00"))

        assertThat(period.opensAt).isEqualTo(kst("2027-01-01T00:00:00"))
        assertThat(period.closesAt).isEqualTo(kst("2027-01-03T00:00:00"))
    }

    @Test
    fun `작성 기간이 끝난 약속의 시작 시각 경계는 판정 시각의 KST 날짜에서 이틀 전 0시다`() {
        // 2027-01-07 00:00 KST 정각에는 2027-01-04 의 약속까지 기간이 끝났다.
        assertThat(CoffeeChatReviewPeriod.closedStartCutoffAt(kst("2027-01-07T00:00:00"))).isEqualTo(kst("2027-01-05T00:00:00"))
        // 같은 KST 날짜 안에서는 경계가 움직이지 않는다.
        assertThat(CoffeeChatReviewPeriod.closedStartCutoffAt(kst("2027-01-07T23:59:59"))).isEqualTo(kst("2027-01-05T00:00:00"))
        // 직전 마이크로초는 전날이라 경계도 하루 앞이다.
        assertThat(CoffeeChatReviewPeriod.closedStartCutoffAt(kst("2027-01-07T00:00:00").minus(1, ChronoUnit.MICROS)))
            .isEqualTo(kst("2027-01-04T00:00:00"))
        // UTC 날짜가 아니라 KST 날짜로 센다. 2027-01-06 15:00 UTC 는 2027-01-07 00:00 KST 다.
        assertThat(CoffeeChatReviewPeriod.closedStartCutoffAt(Instant.parse("2027-01-06T15:00:00Z")))
            .isEqualTo(Instant.parse("2027-01-04T15:00:00Z"))
    }

    @Test
    fun `시작 시각이 경계보다 앞인 약속만 작성 기간이 끝났다`() {
        val now = kst("2027-01-07T00:00:00")
        val cutoff = CoffeeChatReviewPeriod.closedStartCutoffAt(now)
        val lastClosed = cutoff.minus(1, ChronoUnit.MICROS)

        assertThat(CoffeeChatReviewPeriod.of(lastClosed).hasClosedAt(now)).isTrue()
        assertThat(CoffeeChatReviewPeriod.of(cutoff).hasClosedAt(now)).isFalse()
        // 월말과 연말을 넘겨도 같다.
        val newYear = kst("2027-01-02T10:00:00")
        val newYearCutoff = CoffeeChatReviewPeriod.closedStartCutoffAt(newYear)
        assertThat(newYearCutoff).isEqualTo(kst("2026-12-31T00:00:00"))
        assertThat(CoffeeChatReviewPeriod.of(newYearCutoff.minus(1, ChronoUnit.MICROS)).hasClosedAt(newYear)).isTrue()
        assertThat(CoffeeChatReviewPeriod.of(newYearCutoff).hasClosedAt(newYear)).isFalse()
    }

    /** KST 벽시계 시각의 순간. */
    private fun kst(localDateTime: String): Instant = Instant.parse("$localDateTime+09:00")
}
