package core.application.coffeeChat.stats.domain

import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatReviewAggregationRuleTest {
    // 2027-01-04(월) 19:00 KST 약속. 작성 기간은 2027-01-05 00:00 KST 부터 2027-01-07 00:00 KST 직전까지다.
    private val meetingAt = kst("2027-01-04T19:00:00")
    private val period = CoffeeChatReviewPeriod.of(meetingAt)
    private val closesAt = kst("2027-01-07T00:00:00")

    @Test
    fun `만난 후기는 작성 기간이 끝난 순간부터 집계에 든다`() {
        val met = CoffeeChatReviewType.MET

        // 약속 전, 작성 기간 전, 작성 기간 중에는 넣지 않는다.
        listOf(meetingAt.minusSeconds(1), meetingAt, period.opensAt, closesAt.minus(1, ChronoUnit.MICROS)).forEach { now ->
            assertThat(CoffeeChatReviewAggregationRule.isAggregatedAt(met, period, now)).describedAs(now.toString()).isFalse()
        }
        listOf(closesAt, closesAt.plus(1, ChronoUnit.MICROS), closesAt.plus(Duration.ofDays(400))).forEach { now ->
            assertThat(CoffeeChatReviewAggregationRule.isAggregatedAt(met, period, now)).describedAs(now.toString()).isTrue()
        }
    }

    @Test
    fun `노쇼 접수는 작성 기간이 끝나도 집계에 들지 않는다`() {
        listOf(period.opensAt, closesAt, closesAt.plus(Duration.ofDays(30))).forEach { now ->
            assertThat(CoffeeChatReviewAggregationRule.isAggregatedAt(CoffeeChatReviewType.NO_SHOW, period, now)).isFalse()
        }
        assertThat(CoffeeChatReviewAggregationRule.AGGREGATED_TYPES).containsExactly(CoffeeChatReviewType.MET)
    }

    @Test
    fun `저장소에 넘기는 조건은 만난 후기와 작성 기간이 끝난 약속의 시작 시각 경계다`() {
        val criteria = CoffeeChatReviewAggregationRule.criteriaAt(closesAt)

        assertThat(criteria.types).containsExactly(CoffeeChatReviewType.MET)
        // 2027-01-07 00:00 KST 에는 2027-01-04 의 약속까지 기간이 끝났다. 경계는 2027-01-05 00:00 KST 다.
        assertThat(criteria.confirmedStartBefore).isEqualTo(kst("2027-01-05T00:00:00"))
        // 직전 마이크로초에는 2027-01-03 의 약속까지만 끝났다.
        assertThat(CoffeeChatReviewAggregationRule.criteriaAt(closesAt.minus(1, ChronoUnit.MICROS)).confirmedStartBefore)
            .isEqualTo(kst("2027-01-04T00:00:00"))
    }

    @Test
    fun `저장소에 넘기는 조건은 약속마다 판정한 결과와 같은 후기를 고른다`() {
        // KST 자정 앞뒤와 UTC 자정 앞뒤를 모두 지나도록 약속 시각과 판정 시각을 촘촘히 훑는다.
        val starts = generateSequence(kst("2027-01-02T22:00:00")) { it.plus(Duration.ofMinutes(47)) }.take(160).toList()
        val edges = listOf("2027-01-05T00:00:00", "2027-01-06T00:00:00", "2027-01-07T00:00:00", "2027-01-08T00:00:00").map(::kst)
        val nows =
            generateSequence(kst("2027-01-04T21:00:00")) { it.plus(Duration.ofMinutes(53)) }.take(160).toList() +
                edges.flatMap { listOf(it.minus(1, ChronoUnit.MICROS), it, it.plus(1, ChronoUnit.MICROS)) }
        val boundaryStarts = edges.flatMap { listOf(it.minus(1, ChronoUnit.MICROS), it) }

        var included = 0
        nows.forEach { now ->
            val criteria = CoffeeChatReviewAggregationRule.criteriaAt(now)
            (starts + boundaryStarts).forEach { start ->
                val expected =
                    CoffeeChatReviewAggregationRule.isAggregatedAt(CoffeeChatReviewType.MET, CoffeeChatReviewPeriod.of(start), now)
                assertThat(start.isBefore(criteria.confirmedStartBefore))
                    .describedAs("start=$start now=$now")
                    .isEqualTo(expected)
                if (expected) included++
            }
        }
        // 두 결과가 모두 한쪽으로만 나온 것이 아닌지 확인한다.
        assertThat(included).isBetween(1, nows.size * (starts.size + boundaryStarts.size) - 1)
    }

    @Test
    fun `서로 다른 작성자가 3명 이상일 때만 공개하고 후기 건수와 한 줄 후기 수는 보지 않는다`() {
        // 한두 사람이 아무리 많이 써도 공개하지 않는다.
        listOf(tally(0, 0), tally(1, 1), tally(2, 2), tally(100, 2, comments = 100)).forEach {
            assertThat(CoffeeChatReviewAggregationRule.isDisclosed(it)).describedAs(it.toString()).isFalse()
        }
        listOf(tally(3, 3), tally(3, 3, comments = 3), tally(50, 4)).forEach {
            assertThat(CoffeeChatReviewAggregationRule.isDisclosed(it)).describedAs(it.toString()).isTrue()
        }
    }

    private fun tally(
        reviews: Long,
        writers: Long,
        comments: Long = 0,
    ) = CoffeeChatReceivedReviewTally(reviews, writers, comments, minOf(comments, writers))

    private fun kst(local: String): Instant = Instant.parse("$local+09:00")
}
