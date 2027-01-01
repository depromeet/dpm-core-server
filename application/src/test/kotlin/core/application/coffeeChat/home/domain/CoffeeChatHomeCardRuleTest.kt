package core.application.coffeeChat.home.domain

import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.OPEN_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.REQUEST_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.RESPONSE_NEEDED
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.UPCOMING_APPOINTMENT
import core.domain.coffeeChat.home.service.CoffeeChatHomeCardRule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 커피챗 홈 상단 카드 유형의 우선순위: 확정 약속 → 응답할 신청 → 닫힘 → 열림. */
class CoffeeChatHomeCardRuleTest {
    @Test
    fun `확정 약속과 응답할 신청과 열어두기의 모든 조합에서 카드 유형은 우선순위대로 정해진다`() {
        // (다가오는 확정 약속 있음, 응답할 받은 신청 있음, 열어 둠) → 카드
        val expected =
            mapOf(
                Triple(true, true, true) to UPCOMING_APPOINTMENT,
                Triple(true, true, false) to UPCOMING_APPOINTMENT,
                Triple(true, false, true) to UPCOMING_APPOINTMENT,
                Triple(true, false, false) to UPCOMING_APPOINTMENT,
                Triple(false, true, true) to RESPONSE_NEEDED,
                Triple(false, true, false) to RESPONSE_NEEDED,
                Triple(false, false, false) to OPEN_GUIDE,
                Triple(false, false, true) to REQUEST_GUIDE,
            )
        assertThat(expected).hasSize(8)

        expected.forEach { (given, card) ->
            val (hasAppointment, hasRespondable, isOpen) = given
            // 건수가 한 건이든 여러 건이든 같은 카드다.
            listOf(1L, 2L, 7L).forEach { many ->
                assertThat(
                    CoffeeChatHomeCardRule.cardType(
                        upcomingAppointmentCount = if (hasAppointment) many else 0,
                        respondableRequestCount = if (hasRespondable) many else 0,
                        isOpen = isOpen,
                    ),
                ).describedAs("약속=%s 응답할 신청=%s 열림=%s 건수=%s", hasAppointment, hasRespondable, isOpen, many)
                    .isEqualTo(card)
            }
        }
    }

    @Test
    fun `카드 유형은 네 가지이고 모든 유형이 어떤 조합에서든 나온다`() {
        val reachable =
            listOf(0L, 1L)
                .flatMap { appointments ->
                    listOf(0L, 1L).flatMap { respondable ->
                        listOf(true, false).map { CoffeeChatHomeCardRule.cardType(appointments, respondable, it) }
                    }
                }.toSet()

        assertThat(reachable).containsExactlyInAnyOrder(*CoffeeChatHomeCardType.entries.toTypedArray())
        assertThat(CoffeeChatHomeCardType.entries.map { it.name })
            .containsExactly("UPCOMING_APPOINTMENT", "RESPONSE_NEEDED", "OPEN_GUIDE", "REQUEST_GUIDE")
    }

    @Test
    fun `홈에 싣는 다가오는 확정 약속은 최대 다섯 건이다`() {
        assertThat(CoffeeChatHomeCardRule.MAX_UPCOMING_APPOINTMENTS).isEqualTo(5)
    }
}
