package core.application.coffeeChat.schedule.domain

import core.domain.coffeeChat.schedule.vo.CoffeeChatSlotPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CoffeeChatSlotPolicyTest {
    @Test
    fun `시작 시각 선택 간격과 약속 소요 시간은 서로 다른 값으로 받는다`() {
        val policy = CoffeeChatSlotPolicy(selectionIntervalMinutes = 30, durationMinutes = 90)

        assertThat(policy.selectionIntervalMinutes).isEqualTo(30)
        assertThat(policy.durationMinutes).isEqualTo(90)
    }

    @Test
    fun `선택 간격은 30분의 배수이고 하루를 넘지 않아야 한다`() {
        listOf(30, 60, 90, 1440).forEach { interval ->
            assertThat(CoffeeChatSlotPolicy(interval, 60).selectionIntervalMinutes).isEqualTo(interval)
        }
        listOf(-30, 0, 1, 15, 45, 1470).forEach { interval ->
            assertThatThrownBy { CoffeeChatSlotPolicy(interval, 60) }
                .describedAs("간격 $interval")
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `소요 시간은 1분 이상 하루 이하여야 하고 30분 단위가 아니어도 된다`() {
        listOf(1, 30, 45, 60, 1440).forEach { duration ->
            assertThat(CoffeeChatSlotPolicy(30, duration).durationMinutes).isEqualTo(duration)
        }
        listOf(-60, 0, 1441).forEach { duration ->
            assertThatThrownBy { CoffeeChatSlotPolicy(30, duration) }
                .describedAs("소요 시간 $duration")
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun `시작 시각 격자는 자정부터 선택 간격마다 하나씩이고 24시는 포함하지 않는다`() {
        assertThat(CoffeeChatSlotPolicy(30, 60).startMinuteGrid().toList()).isEqualTo((0..1410 step 30).toList())
        assertThat(CoffeeChatSlotPolicy(60, 60).startMinuteGrid().toList()).isEqualTo((0..1380 step 60).toList())
        assertThat(CoffeeChatSlotPolicy(1440, 60).startMinuteGrid().toList()).containsExactly(0)
    }
}
