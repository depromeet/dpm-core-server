package core.application.coffeeChat.stats.domain

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.stats.vo.CoffeeChatReviewKeywordCount
import core.domain.coffeeChat.stats.vo.CoffeeChatStatRate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CoffeeChatReviewKeywordCountTest {
    @Test
    fun `집계 대상 후기가 없으면 키워드 목록은 비어 있다`() {
        assertThat(CoffeeChatReviewKeywordCount.listOf(0, emptyMap())).isEmpty()
    }

    @Test
    fun `후기가 있으면 키워드 전부를 건수 내림차순으로 주고 같으면 선언 순서다`() {
        val counts = mapOf(INDUSTRY_INSIGHT to 3L, COMFORTABLE to 5L, NEW_PERSPECTIVE to 3L, CLEAR_EXPLANATION to 1L)

        val keywords = CoffeeChatReviewKeywordCount.listOf(6, counts)

        // 3건으로 같은 NEW_PERSPECTIVE 와 INDUSTRY_INSIGHT 는 선언 순서대로, 아무도 고르지 않은 WELL_PREPARED 는 0건으로 마지막이다.
        assertThat(keywords.map { it.keyword })
            .containsExactly(COMFORTABLE, NEW_PERSPECTIVE, INDUSTRY_INSIGHT, CLEAR_EXPLANATION, WELL_PREPARED)
        assertThat(keywords.map { it.count }).containsExactly(5L, 3L, 3L, 1L, 0L)
        assertThat(keywords.map { it.ratePercent }).containsExactly(83, 50, 50, 17, 0)
    }

    @Test
    fun `건수가 모두 같으면 선언 순서 그대로다`() {
        val keywords = CoffeeChatReviewKeywordCount.listOf(2, CoffeeChatReviewKeyword.entries.associateWith { 2L })

        assertThat(keywords.map { it.keyword }).containsExactlyElementsOf(CoffeeChatReviewKeyword.entries)
        assertThat(keywords.map { it.ratePercent }).containsOnly(100)
    }

    @Test
    fun `한 키워드의 건수가 후기 수보다 많을 수 없다`() {
        assertThatThrownBy { CoffeeChatReviewKeywordCount.listOf(1, mapOf(COMFORTABLE to 2L)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `비율은 정수 퍼센트로 반올림하고 분모가 0 이면 없다`() {
        assertThat(CoffeeChatStatRate.percentOf(0, 0)).isNull()
        assertThat(CoffeeChatStatRate.percentOf(0, 3)).isEqualTo(0)
        assertThat(CoffeeChatStatRate.percentOf(1, 3)).isEqualTo(33)
        assertThat(CoffeeChatStatRate.percentOf(2, 3)).isEqualTo(67)
        assertThat(CoffeeChatStatRate.percentOf(1, 8)).isEqualTo(13)
        assertThat(CoffeeChatStatRate.percentOf(1, 200)).isEqualTo(1)
        assertThat(CoffeeChatStatRate.percentOf(1, 201)).isEqualTo(0)
        assertThat(CoffeeChatStatRate.percentOf(3, 3)).isEqualTo(100)
    }
}
