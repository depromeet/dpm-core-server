package core.application.coffeeChat.review.domain

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.exception.CoffeeChatReviewViolation
import core.domain.coffeeChat.review.exception.InvalidCoffeeChatReviewException
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatReviewContentTest {
    @Test
    fun `키워드는 다섯 가지다`() {
        assertThat(CoffeeChatReviewKeyword.entries)
            .containsExactly(NEW_PERSPECTIVE, WELL_PREPARED, COMFORTABLE, CLEAR_EXPLANATION, INDUSTRY_INSIGHT)
    }

    @Test
    fun `만난 후기는 키워드 하나만으로 쓸 수 있고 한 줄 후기는 없어도 된다`() {
        val content = CoffeeChatReviewContent.of(CoffeeChatReviewType.MET, listOf(COMFORTABLE), null)

        assertThat(content.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(content.keywords).containsExactly(COMFORTABLE)
        assertThat(content.comment).isNull()
    }

    @Test
    fun `키워드는 다섯 개까지 모두 고를 수 있고 선언 순서로 정렬된다`() {
        val content =
            CoffeeChatReviewContent.of(
                CoffeeChatReviewType.MET,
                listOf(INDUSTRY_INSIGHT, NEW_PERSPECTIVE, CLEAR_EXPLANATION, COMFORTABLE, WELL_PREPARED),
                null,
            )

        assertThat(content.keywords)
            .containsExactly(NEW_PERSPECTIVE, WELL_PREPARED, COMFORTABLE, CLEAR_EXPLANATION, INDUSTRY_INSIGHT)
    }

    @Test
    fun `만난 후기에 키워드가 없으면 거절한다`() {
        assertThat(violationOf { met(keywords = emptyList()) }).isEqualTo(CoffeeChatReviewViolation.KEYWORDS_EMPTY)
        assertThat(violationOf { met(keywords = null) }).isEqualTo(CoffeeChatReviewViolation.KEYWORDS_EMPTY)
        // 한 줄 후기만으로는 쓸 수 없다.
        assertThat(violationOf { met(keywords = emptyList(), comment = "좋았어요") })
            .isEqualTo(CoffeeChatReviewViolation.KEYWORDS_EMPTY)
    }

    @Test
    fun `같은 키워드를 두 번 보내면 거절한다`() {
        assertThat(violationOf { met(keywords = listOf(COMFORTABLE, COMFORTABLE)) })
            .isEqualTo(CoffeeChatReviewViolation.KEYWORDS_DUPLICATED)
        assertThat(violationOf { met(keywords = listOf(COMFORTABLE, WELL_PREPARED, COMFORTABLE)) })
            .isEqualTo(CoffeeChatReviewViolation.KEYWORDS_DUPLICATED)
    }

    @Test
    fun `한 줄 후기는 300자까지이고 받은 그대로 둔다`() {
        val max = "가".repeat(300)

        assertThat(met(comment = max).comment).isEqualTo(max)
        assertThat(met(comment = "가").comment).isEqualTo("가")
        // 앞뒤 공백과 줄바꿈을 다듬지 않는다.
        assertThat(met(comment = "  좋았어요\n또 만나요 ").comment).isEqualTo("  좋았어요\n또 만나요 ")
        assertThat(violationOf { met(comment = "가".repeat(301)) }).isEqualTo(CoffeeChatReviewViolation.COMMENT_TOO_LONG)
    }

    @Test
    fun `한 줄 후기의 글자 수는 코드포인트로 센다`() {
        // 이모지 한 개는 UTF-16 두 단위지만 한 글자다.
        val emoji = "\uD83D\uDE00"

        assertThat(met(comment = emoji.repeat(300)).comment).hasSize(600)
        assertThat(violationOf { met(comment = emoji.repeat(301)) }).isEqualTo(CoffeeChatReviewViolation.COMMENT_TOO_LONG)
    }

    @Test
    fun `한 줄 후기를 보냈는데 비었거나 공백뿐이면 거절한다`() {
        listOf("", " ", "   ", "\n", "\t \n", "\u3000").forEach { blank ->
            assertThat(violationOf { met(comment = blank) })
                .describedAs("[$blank]")
                .isEqualTo(CoffeeChatReviewViolation.COMMENT_BLANK)
        }
    }

    @Test
    fun `한 줄 후기에 짝이 없는 서로게이트가 있으면 거절한다`() {
        listOf("좋았어요\uD83D", "\uDE00좋았어요", "좋\uD83D았어요").forEach { malformed ->
            assertThat(violationOf { met(comment = malformed) }).isEqualTo(CoffeeChatReviewViolation.COMMENT_MALFORMED)
        }
    }

    @Test
    fun `노쇼는 키워드와 한 줄 후기 없이 접수한다`() {
        listOf(null, emptyList<CoffeeChatReviewKeyword>()).forEach { keywords ->
            val content = CoffeeChatReviewContent.of(CoffeeChatReviewType.NO_SHOW, keywords, null)

            assertThat(content.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
            assertThat(content.keywords).isEmpty()
            assertThat(content.comment).isNull()
        }
    }

    @Test
    fun `노쇼에 키워드나 한 줄 후기를 붙이면 거절한다`() {
        assertThat(violationOf { noShow(keywords = listOf(COMFORTABLE)) })
            .isEqualTo(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
        assertThat(violationOf { noShow(comment = "오지 않았어요") })
            .isEqualTo(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
        // 빈 문자열과 공백도 보낸 것이다.
        assertThat(violationOf { noShow(comment = "") }).isEqualTo(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
        assertThat(violationOf { noShow(comment = " ") }).isEqualTo(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
        assertThat(violationOf { noShow(keywords = listOf(COMFORTABLE), comment = "오지 않았어요") })
            .isEqualTo(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
    }

    @Test
    fun `문자열 표현에는 종류와 키워드와 한 줄 후기가 없다`() {
        val secret = "비밀로 남긴 한 줄"
        val texts =
            listOf(
                met(keywords = listOf(COMFORTABLE, INDUSTRY_INSIGHT), comment = secret).toString(),
                noShow().toString(),
                // 위반 예외의 메시지에도 입력값이 없다.
                catchThrowable { met(comment = secret.repeat(100)) }.toString(),
            )

        texts.forEach { text ->
            assertThat(text).doesNotContain(secret, "COMFORTABLE", "INDUSTRY_INSIGHT", "MET", "NO_SHOW")
        }
    }

    private fun met(
        keywords: List<CoffeeChatReviewKeyword>? = listOf(COMFORTABLE),
        comment: String? = null,
    ) = CoffeeChatReviewContent.of(CoffeeChatReviewType.MET, keywords, comment)

    private fun noShow(
        keywords: List<CoffeeChatReviewKeyword>? = null,
        comment: String? = null,
    ) = CoffeeChatReviewContent.of(CoffeeChatReviewType.NO_SHOW, keywords, comment)

    private fun violationOf(block: () -> Unit): CoffeeChatReviewViolation {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(InvalidCoffeeChatReviewException::class.java)
        return (thrown as InvalidCoffeeChatReviewException).violation
    }
}
