package core.domain.coffeeChat.stats.vo

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword

/**
 * 받은 후기에서 키워드 하나가 선택된 정도.
 *
 * @property count 이 키워드를 고른 후기 수
 * @property ratePercent 집계 대상 후기 가운데 이 키워드를 고른 후기의 비율(정수 퍼센트)
 */
data class CoffeeChatReviewKeywordCount(
    val keyword: CoffeeChatReviewKeyword,
    val count: Long,
    val ratePercent: Int,
) {
    companion object {
        /**
         * 집계 대상 후기 [reviewCount] 건에서 키워드별 선택 건수 [counts] 로 목록을 만든다.
         *
         * - 후기가 한 건도 없으면 빈 리스트다. 0건짜리 항목을 채워 넣지 않는다.
         * - 후기가 있으면 키워드 전부를 준다. 아무도 고르지 않은 키워드는 0건이다.
         * - 순서는 건수가 많은 순이고, 같으면 [CoffeeChatReviewKeyword] 의 선언 순서다.
         */
        fun listOf(
            reviewCount: Long,
            counts: Map<CoffeeChatReviewKeyword, Long>,
        ): List<CoffeeChatReviewKeywordCount> {
            require(reviewCount >= 0) { "review count must not be negative" }
            if (reviewCount == 0L) return emptyList()
            val byCountThenDeclaration =
                compareByDescending<CoffeeChatReviewKeywordCount> { it.count }.thenBy { it.keyword.ordinal }
            return CoffeeChatReviewKeyword.entries
                .map { keyword ->
                    val count = counts[keyword] ?: 0L
                    CoffeeChatReviewKeywordCount(
                        keyword = keyword,
                        count = count,
                        ratePercent = checkNotNull(CoffeeChatStatRate.percentOf(count, reviewCount)),
                    )
                }.sortedWith(byCountThenDeclaration)
        }
    }
}
