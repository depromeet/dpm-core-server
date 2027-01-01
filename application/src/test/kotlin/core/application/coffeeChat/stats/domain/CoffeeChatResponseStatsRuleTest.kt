package core.application.coffeeChat.stats.domain

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.CONFIRMED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.EXPIRED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.PENDING
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.REJECTED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.WITHDRAWN
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedRequestTally
import core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule
import core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule.Outcome
import core.domain.coffeeChat.stats.vo.CoffeeChatResponseStats
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class CoffeeChatResponseStatsRuleTest {
    @Test
    fun `수락과 거절은 응답 기한이 지났는지와 무관하게 응답이다`() {
        listOf(CONFIRMED, REJECTED).forEach { status ->
            listOf(false, true).forEach { duePassed ->
                assertThat(CoffeeChatResponseStatsRule.outcomeOf(status, duePassed))
                    .describedAs("$status duePassed=$duePassed")
                    .isEqualTo(Outcome.RESPONDED)
            }
        }
    }

    @Test
    fun `만료로 저장된 신청과 기한이 지난 대기 신청은 무응답이다`() {
        assertThat(CoffeeChatResponseStatsRule.outcomeOf(EXPIRED, true)).isEqualTo(Outcome.UNANSWERED)
        // 만료 전환이 늦게 돌아 대기로 남아 있어도 기한이 지났으면 무응답이다.
        assertThat(CoffeeChatResponseStatsRule.outcomeOf(PENDING, true)).isEqualTo(Outcome.UNANSWERED)
    }

    @Test
    fun `기한이 남은 대기 신청과 응답 전에 철회된 신청은 세지 않는다`() {
        assertThat(CoffeeChatResponseStatsRule.outcomeOf(PENDING, false)).isEqualTo(Outcome.NOT_COUNTED)
        listOf(false, true).forEach { duePassed ->
            assertThat(CoffeeChatResponseStatsRule.outcomeOf(WITHDRAWN, duePassed)).isEqualTo(Outcome.NOT_COUNTED)
        }
    }

    @Test
    fun `모든 상태에 자리가 정해져 있다`() {
        CoffeeChatRequestStatus.entries.forEach { status ->
            listOf(false, true).forEach { duePassed ->
                assertThat(CoffeeChatResponseStatsRule.outcomeOf(status, duePassed)).isNotNull()
            }
        }
    }

    @Test
    fun `분모는 응답과 무응답의 합이고 분자는 응답이다`() {
        val stats =
            CoffeeChatResponseStatsRule.summarize(
                listOf(
                    tally(CONFIRMED, duePassed = true, count = 2, hours = 10),
                    tally(CONFIRMED, duePassed = false, count = 1, hours = 2),
                    tally(REJECTED, duePassed = true, count = 3, hours = 6),
                    tally(EXPIRED, duePassed = true, count = 1, hours = 0),
                    tally(PENDING, duePassed = true, count = 1, hours = 0),
                    tally(PENDING, duePassed = false, count = 4, hours = 0),
                    tally(WITHDRAWN, duePassed = true, count = 5, hours = 30),
                    tally(WITHDRAWN, duePassed = false, count = 2, hours = 4),
                ),
            )

        // 응답 6(수락 3 + 거절 3) + 무응답 2(만료 1 + 기한 지난 대기 1). 대기 4건과 철회 7건은 빠진다.
        assertThat(stats.settledCount).isEqualTo(8)
        assertThat(stats.respondedInTimeCount).isEqualTo(6)
        assertThat(stats.responseRatePercent).isEqualTo(75)
        // 평균은 응답한 6건의 합(10 + 2 + 6 시간)만으로 낸다. 철회까지 걸린 시간은 들어가지 않는다.
        assertThat(stats.totalResponseTime).isEqualTo(Duration.ofHours(18))
        assertThat(stats.averageResponseTime).isEqualTo(Duration.ofHours(3))
        assertThat(stats.averageResponseSeconds).isEqualTo(10_800)
    }

    @Test
    fun `받은 신청이 없으면 건수는 0 이고 비율과 평균은 없다`() {
        val stats = CoffeeChatResponseStatsRule.summarize(emptyList())

        assertThat(stats).isEqualTo(CoffeeChatResponseStats.EMPTY)
        assertThat(stats.settledCount).isZero()
        assertThat(stats.respondedInTimeCount).isZero()
        assertThat(stats.responseRatePercent).isNull()
        assertThat(stats.averageResponseTime).isNull()
        assertThat(stats.averageResponseSeconds).isNull()
    }

    @Test
    fun `셀 신청이 없으면 대기와 철회가 있어도 비율과 평균은 없다`() {
        val stats =
            CoffeeChatResponseStatsRule.summarize(
                listOf(
                    tally(PENDING, duePassed = false, count = 3, hours = 0),
                    tally(WITHDRAWN, duePassed = true, count = 2, hours = 5),
                ),
            )

        assertThat(stats.settledCount).isZero()
        assertThat(stats.responseRatePercent).isNull()
        assertThat(stats.averageResponseSeconds).isNull()
    }

    @Test
    fun `응답 없이 기한만 지났으면 응답률은 0 이고 평균은 없다`() {
        val stats = CoffeeChatResponseStatsRule.summarize(listOf(tally(EXPIRED, duePassed = true, count = 2, hours = 0)))

        assertThat(stats.settledCount).isEqualTo(2)
        assertThat(stats.respondedInTimeCount).isZero()
        // 분모가 있으므로 0% 는 실제 값이다. 평균은 낼 응답이 없어 null 이다.
        assertThat(stats.responseRatePercent).isEqualTo(0)
        assertThat(stats.averageResponseSeconds).isNull()
    }

    @Test
    fun `평균 응답 시간은 초 미만을 반올림한다`() {
        fun average(total: Duration) = CoffeeChatResponseStats(2, 2, total).averageResponseSeconds

        // 2건의 합이 2.998초면 평균 1.499초, 3초면 평균 1.5초다.
        assertThat(average(Duration.ofMillis(2_998))).isEqualTo(1)
        assertThat(average(Duration.ofMillis(3_000))).isEqualTo(2)
        assertThat(average(Duration.ZERO)).isEqualTo(0)
    }

    @Test
    fun `분자가 분모보다 크거나 응답 시간이 음수인 통계는 만들 수 없다`() {
        assertThatThrownBy { CoffeeChatResponseStats(1, 2, Duration.ZERO) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CoffeeChatResponseStats(1, 1, Duration.ofSeconds(-1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun tally(
        status: CoffeeChatRequestStatus,
        duePassed: Boolean,
        count: Long,
        hours: Long,
    ) = CoffeeChatReceivedRequestTally(status, duePassed, count, Duration.ofHours(hours))
}
