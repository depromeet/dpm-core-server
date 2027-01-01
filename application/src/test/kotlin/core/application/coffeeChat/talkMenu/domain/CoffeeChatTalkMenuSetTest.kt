package core.application.coffeeChat.talkMenu.domain

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.exception.CoffeeChatTalkMenuViolation
import core.domain.coffeeChat.talkMenu.exception.InvalidCoffeeChatTalkMenuException
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuSet
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuSetTest {
    @Test
    fun `한 세트는 9개이고 한 문구는 100자까지다`() {
        // 화면(3x3 자판기)과 맞물린 값이라 바꾸면 이 테스트가 먼저 알려 준다.
        assertThat(CoffeeChatTalkMenu.SET_SIZE).isEqualTo(9)
        assertThat(CoffeeChatTalkMenu.MAX_CONTENT_LENGTH).isEqualTo(100)
    }

    @Test
    fun `보낸 순서를 그대로 두고 문구의 앞뒤 공백만 뗀다`() {
        val set = CoffeeChatTalkMenuSet.of(contents(0 to "  온 이유\t", 8 to "\n같이 해볼 것 "))

        assertThat(set.contents).hasSize(9)
        assertThat(set.contents.first()).isEqualTo("온 이유")
        assertThat(set.contents.last()).isEqualTo("같이 해볼 것")
        assertThat(set.contents.subList(1, 8)).containsExactlyElementsOf(contents().subList(1, 8))
    }

    @Test
    fun `개수가 9개가 아니면 받지 않는다`() {
        listOf(0, 1, 8, 10, 18).forEach { size ->
            assertThat(violationOf((1..size).map { "메뉴$it" }))
                .describedAs("%d개", size)
                .isEqualTo(CoffeeChatTalkMenuViolation.COUNT_MISMATCH)
        }
    }

    @Test
    fun `비었거나 공백뿐인 문구는 받지 않는다`() {
        listOf("", " ", "   ", "\t", "\n", " \r\n ").forEach { blank ->
            assertThat(violationOf(contents(4 to blank)))
                .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_BLANK)
        }
    }

    @Test
    fun `문구 길이는 공백을 뗀 뒤의 글자 수로 센다`() {
        val max = "가".repeat(100)

        assertThat(CoffeeChatTalkMenuSet.of(contents(2 to max)).contents[2]).isEqualTo(max)
        assertThat(CoffeeChatTalkMenuSet.of(contents(2 to "  $max  ")).contents[2]).isEqualTo(max)
        assertThat(violationOf(contents(2 to max + "가")))
            .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_TOO_LONG)
    }

    @Test
    fun `이모지는 한 글자로 센다`() {
        val emoji = "☕".repeat(50) + "😀".repeat(50)

        assertThat(CoffeeChatTalkMenuSet.of(contents(0 to emoji)).contents[0]).isEqualTo(emoji)
        assertThat(violationOf(contents(0 to emoji + "😀")))
            .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_TOO_LONG)
    }

    @Test
    fun `문구 안의 줄바꿈과 탭, 유니코드 줄·문단 구분자, 짝이 없는 서로게이트는 받지 않는다`() {
        // U+2028(LINE SEPARATOR), U+2029(PARAGRAPH SEPARATOR)는 제어 문자로 분류되지 않지만 줄을 나눈다.
        listOf(
            "첫 줄\n둘째 줄",
            "탭\t문자",
            "널\u0000문자",
            "첫 줄\u2028둘째 줄",
            "첫 문단\u2029둘째 문단",
            "깨진\uD83D글자",
            "\uDE00",
        ).forEach { malformed ->
            assertThat(violationOf(contents(7 to malformed)))
                .describedAs(malformed)
                .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_MALFORMED)
        }
    }

    @Test
    fun `공백을 뗀 뒤 글자 그대로 같은 문구가 둘이면 받지 않는다`() {
        assertThat(violationOf(contents(8 to "메뉴1")))
            .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_DUPLICATED)
        assertThat(violationOf(contents(8 to " 메뉴1 ")))
            .isEqualTo(CoffeeChatTalkMenuViolation.CONTENT_DUPLICATED)
    }

    @Test
    fun `대소문자나 안쪽 공백이 다르면 다른 문구다`() {
        val set = CoffeeChatTalkMenuSet.of(contents(0 to "Coffee FREE", 1 to "coffee free", 2 to "coffee  free"))

        assertThat(set.contents.take(3)).containsExactly("Coffee FREE", "coffee free", "coffee  free")
    }

    /** "메뉴1" ~ "메뉴9" 에서 [replaced] 의 자리(0 부터)만 바꾼 목록. */
    private fun contents(vararg replaced: Pair<Int, String>): List<String> {
        val byIndex = replaced.toMap()
        return (0..8).map { byIndex[it] ?: "메뉴${it + 1}" }
    }

    private fun violationOf(contents: List<String>): CoffeeChatTalkMenuViolation = (catchThrowable { CoffeeChatTalkMenuSet.of(contents) } as InvalidCoffeeChatTalkMenuException).violation
}
