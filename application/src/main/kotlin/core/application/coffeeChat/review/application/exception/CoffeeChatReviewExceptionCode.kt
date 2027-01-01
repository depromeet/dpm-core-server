package core.application.coffeeChat.review.application.exception

import core.application.common.exception.ExceptionCode
import core.domain.coffeeChat.review.exception.CoffeeChatReviewViolation
import org.springframework.http.HttpStatus

/**
 * 커피챗 후기 오류 코드.
 * 400 은 요청 본문만 고치면 되는 입력 오류, 409 는 약속의 지금 상태나 시각 때문에 받을 수 없는 경우다.
 * 없는 신청과 당사자가 아닌 회원은 신청 API 와 같은 COFFEE_CHAT_REQUEST-404-02 로 답한다(여기에 코드를 따로 두지 않는다).
 */
enum class CoffeeChatReviewExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_KEYWORDS(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REVIEW-400-01",
        "만난 후기에는 키워드를 1개 이상 골라야 하며 같은 키워드를 두 번 보낼 수 없습니다",
    ),
    INVALID_COMMENT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REVIEW-400-02",
        "한 줄 후기는 1자 이상 300자 이하여야 하며 공백만으로는 보낼 수 없습니다",
    ),
    NO_SHOW_CONTENT_NOT_ALLOWED(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REVIEW-400-03",
        "노쇼 접수에는 키워드와 한 줄 후기를 함께 보낼 수 없습니다",
    ),
    REQUEST_NOT_CONFIRMED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REVIEW-409-01",
        "일정이 확정된 커피챗에만 후기를 남길 수 있습니다",
    ),
    PERIOD_NOT_STARTED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REVIEW-409-02",
        "후기는 약속 다음 날부터 작성할 수 있습니다",
    ),
    PERIOD_ENDED(HttpStatus.CONFLICT, "COFFEE_CHAT_REVIEW-409-03", "후기 작성 기한이 지났습니다"),
    ALREADY_WRITTEN(HttpStatus.CONFLICT, "COFFEE_CHAT_REVIEW-409-04", "이미 후기를 작성한 커피챗입니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message

    companion object {
        /** 도메인이 알려 준 입력 규칙 위반에 대응하는 오류 코드. */
        fun of(violation: CoffeeChatReviewViolation): CoffeeChatReviewExceptionCode =
            when (violation) {
                CoffeeChatReviewViolation.KEYWORDS_EMPTY,
                CoffeeChatReviewViolation.KEYWORDS_DUPLICATED,
                -> INVALID_KEYWORDS
                CoffeeChatReviewViolation.COMMENT_BLANK,
                CoffeeChatReviewViolation.COMMENT_TOO_LONG,
                CoffeeChatReviewViolation.COMMENT_MALFORMED,
                -> INVALID_COMMENT
                CoffeeChatReviewViolation.NO_SHOW_CONTENT_NOT_ALLOWED -> NO_SHOW_CONTENT_NOT_ALLOWED
            }
    }
}
