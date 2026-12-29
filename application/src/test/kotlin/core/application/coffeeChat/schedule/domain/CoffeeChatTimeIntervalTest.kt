package core.application.coffeeChat.schedule.domain

import core.domain.coffeeChat.schedule.vo.CoffeeChatTimeInterval
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class CoffeeChatTimeIntervalTest {
    private val base = Instant.parse("2027-01-04T09:00:00Z")

    private fun interval(
        startMinute: Long,
        endMinute: Long,
    ) = CoffeeChatTimeInterval(base.plusSeconds(startMinute * 60), base.plusSeconds(endMinute * 60))

    @Test
    fun `시작이 끝과 같거나 끝보다 늦은 구간은 만들 수 없다`() {
        assertThatThrownBy { interval(60, 60) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { interval(61, 60) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(CoffeeChatTimeInterval(base, base.plusNanos(1)).startAt).isEqualTo(base)
    }

    @Test
    fun `일부만 걸치거나 한쪽이 다른 쪽을 품거나 똑같은 구간은 겹친다`() {
        val target = interval(60, 120)

        listOf(
            interval(30, 61),
            interval(119, 150),
            interval(0, 180),
            interval(70, 110),
            interval(60, 120),
            interval(60, 90),
            interval(90, 120),
        ).forEach { other ->
            assertThat(target.overlaps(other)).describedAs("$target vs $other").isTrue()
            assertThat(other.overlaps(target)).describedAs("$other vs $target").isTrue()
        }
    }

    @Test
    fun `끝과 시작이 맞닿기만 한 구간은 어느 방향으로 물어도 겹치지 않는다`() {
        val earlier = interval(0, 60)
        val later = interval(60, 120)

        assertThat(earlier.overlaps(later)).isFalse()
        assertThat(later.overlaps(earlier)).isFalse()
    }

    @Test
    fun `맞닿은 지점을 1ns 라도 넘으면 겹친다`() {
        val target = interval(60, 120)

        assertThat(target.overlaps(CoffeeChatTimeInterval(base, target.startAt.plusNanos(1)))).isTrue()
        assertThat(target.overlaps(CoffeeChatTimeInterval(target.endAt.minusNanos(1), target.endAt.plusSeconds(60)))).isTrue()
    }

    @Test
    fun `떨어져 있는 구간은 겹치지 않는다`() {
        assertThat(interval(0, 30).overlaps(interval(60, 120))).isFalse()
        assertThat(interval(60, 120).overlaps(interval(0, 30))).isFalse()
    }
}
