package core.domain.coffeeChat.review.exception

/** 후기 입력이 어긴 규칙. application 레이어가 오류 코드로 바꾼다. */
enum class CoffeeChatReviewViolation {
    /** 만난 후기인데 키워드가 없다. */
    KEYWORDS_EMPTY,

    /** 같은 키워드를 두 번 보냈다. */
    KEYWORDS_DUPLICATED,

    /** 한 줄 후기를 보냈는데 비어 있거나 공백뿐이다. */
    COMMENT_BLANK,
    COMMENT_TOO_LONG,

    /** 짝이 없는 서로게이트처럼 저장할 수 없는 글자가 있다. */
    COMMENT_MALFORMED,

    /** 노쇼 접수에 키워드나 한 줄 후기를 붙였다. */
    NO_SHOW_CONTENT_NOT_ALLOWED,
}
