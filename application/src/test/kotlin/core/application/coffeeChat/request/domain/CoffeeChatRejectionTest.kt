package core.application.coffeeChat.request.domain

import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException
import core.domain.coffeeChat.request.vo.CoffeeChatRejection
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatRejectionTest {
    @Test
    fun `고르는 사유는 사유 글 없이 만든다`() {
        listOf(
            CoffeeChatRejectReason.SCHEDULE_MISMATCH,
            CoffeeChatRejectReason.NO_CAPACITY,
            CoffeeChatRejectReason.DIFFERENT_INTEREST,
        ).forEach { reason ->
            val rejection = CoffeeChatRejection.of(reason, null)

            assertThat(rejection.reason).isEqualTo(reason)
            assertThat(rejection.detail).isNull()
        }
        assertThat(CoffeeChatRejectReason.entries.map { it.name })
            .containsExactly("SCHEDULE_MISMATCH", "NO_CAPACITY", "DIFFERENT_INTEREST", "CUSTOM")
    }

    @Test
    fun `고르는 사유에는 빈 문자열을 포함해 어떤 사유 글도 붙일 수 없다`() {
        listOf("", " ", "바빠서요").forEach { detail ->
            assertThat(violationOf { CoffeeChatRejection.of(CoffeeChatRejectReason.NO_CAPACITY, detail) })
                .describedAs("[$detail]")
                .isEqualTo(CoffeeChatRequestViolation.REJECT_DETAIL_NOT_ALLOWED)
        }
    }

    @Test
    fun `직접 입력은 사유 글이 있어야 하고 공백만으로는 안 된다`() {
        listOf(null, "", " ", "\n\t", "\u3000").forEach { detail ->
            assertThat(violationOf { CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, detail) })
                .describedAs("[$detail]")
                .isEqualTo(CoffeeChatRequestViolation.REJECT_DETAIL_BLANK)
        }
    }

    @Test
    fun `직접 입력 사유 글은 코드포인트 300자까지 받고 받은 그대로 둔다`() {
        // 이모지는 UTF-16 두 단위지만 한 글자로 센다.
        val limit = "가".repeat(299) + "\uD83D\uDE00"
        assertThat(CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, limit).detail).isEqualTo(limit)
        assertThat(CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, "  이번 달은 어려워요 ").detail)
            .isEqualTo("  이번 달은 어려워요 ")
        assertThat(CoffeeChatRejection.MAX_DETAIL_LENGTH).isEqualTo(300)

        assertThat(violationOf { CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, limit + "가") })
            .isEqualTo(CoffeeChatRequestViolation.REJECT_DETAIL_TOO_LONG)
    }

    @Test
    fun `짝이 없는 서로게이트가 있는 사유 글은 받지 않는다`() {
        listOf("어려워요\uD83D", "\uDE00어려워요").forEach { detail ->
            assertThat(violationOf { CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, detail) })
                .isEqualTo(CoffeeChatRequestViolation.REJECT_DETAIL_MALFORMED)
        }
    }

    @Test
    fun `문자열 표현에는 사유 글이 들어가지 않는다`() {
        val rejection = CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, "개인 사정이 있어요")

        assertThat(rejection.toString()).contains("CUSTOM").doesNotContain("개인 사정")
    }

    private fun violationOf(block: () -> Unit): CoffeeChatRequestViolation {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(InvalidCoffeeChatRequestException::class.java)
        return (thrown as InvalidCoffeeChatRequestException).violation
    }
}
