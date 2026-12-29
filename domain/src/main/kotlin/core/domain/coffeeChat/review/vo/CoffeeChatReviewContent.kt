package core.domain.coffeeChat.review.vo

import core.domain.coffeeChat.request.vo.codePointLength
import core.domain.coffeeChat.request.vo.hasUnpairedSurrogate
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.exception.CoffeeChatReviewViolation
import core.domain.coffeeChat.review.exception.InvalidCoffeeChatReviewException

/**
 * 후기 내용 한 벌. 본문만 보고 판단할 수 있는 규칙을 모두 통과한 값이다.
 *
 * - 만난 경우([CoffeeChatReviewType.MET]): 키워드를 하나 이상 고른다. 같은 키워드를 두 번 보내면 거절한다.
 *   한 줄 후기([comment])는 보내지 않아도 된다(null). 보냈다면 공백만으로는 안 되고 1 ~ 300자다.
 *   글자 수는 신청의 이야기·거절 사유와 같이 유니코드 코드포인트로 세고, 받은 그대로 저장한다(앞뒤를 다듬지 않는다).
 *   짝이 없는 서로게이트가 있으면 저장할 수 없는 글자라 거절한다.
 * - 노쇼([CoffeeChatReviewType.NO_SHOW]): 키워드와 한 줄 후기를 받지 않는다. 키워드를 하나라도 보내거나
 *   한 줄 후기를 보내면(빈 문자열 포함) 거절한다. 키워드 목록이 없거나 비어 있는 것은 보내지 않은 것으로 본다.
 * 키워드는 선언 순서([CoffeeChatReviewKeyword])로 정렬해 들고 있다. 고른 순서는 남기지 않는다.
 *
 * 로그에 만남 여부·키워드·한 줄 후기가 남지 않도록 [toString] 은 아무 값도 내보내지 않는다.
 */
class CoffeeChatReviewContent private constructor(
    val type: CoffeeChatReviewType,
    val keywords: List<CoffeeChatReviewKeyword>,
    val comment: String?,
) {
    override fun toString(): String = "CoffeeChatReviewContent(***)"

    companion object {
        const val MAX_COMMENT_LENGTH = 300

        fun of(
            type: CoffeeChatReviewType,
            keywords: List<CoffeeChatReviewKeyword>?,
            comment: String?,
        ): CoffeeChatReviewContent =
            when (type) {
                CoffeeChatReviewType.MET -> met(keywords.orEmpty(), comment)
                CoffeeChatReviewType.NO_SHOW -> {
                    if (!keywords.isNullOrEmpty() || comment != null) {
                        violation(CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED)
                    }
                    CoffeeChatReviewContent(type, emptyList(), null)
                }
            }

        /** 저장소에서 읽은 값을 그대로 복원한다. 키워드만 선언 순서로 맞춘다. */
        fun restore(
            type: CoffeeChatReviewType,
            keywords: Collection<CoffeeChatReviewKeyword>,
            comment: String?,
        ): CoffeeChatReviewContent = CoffeeChatReviewContent(type, keywords.sorted(), comment)

        private fun met(
            keywords: List<CoffeeChatReviewKeyword>,
            comment: String?,
        ): CoffeeChatReviewContent {
            if (keywords.isEmpty()) violation(CoffeeChatReviewViolation.KEYWORDS_EMPTY)
            if (keywords.distinct().size != keywords.size) violation(CoffeeChatReviewViolation.KEYWORDS_DUPLICATED)
            if (comment != null) {
                if (comment.isBlank()) violation(CoffeeChatReviewViolation.COMMENT_BLANK)
                if (comment.hasUnpairedSurrogate()) violation(CoffeeChatReviewViolation.COMMENT_MALFORMED)
                if (comment.codePointLength() > MAX_COMMENT_LENGTH) {
                    violation(CoffeeChatReviewViolation.COMMENT_TOO_LONG)
                }
            }
            return CoffeeChatReviewContent(CoffeeChatReviewType.MET, keywords.sorted(), comment)
        }

        private fun violation(violation: CoffeeChatReviewViolation): Nothing =
            throw InvalidCoffeeChatReviewException(violation)
    }
}
