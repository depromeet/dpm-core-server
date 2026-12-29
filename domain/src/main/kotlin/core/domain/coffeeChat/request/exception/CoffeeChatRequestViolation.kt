package core.domain.coffeeChat.request.exception

/** 신청·응답 입력이 어긴 규칙. application 레이어가 오류 코드로 바꾼다. */
enum class CoffeeChatRequestViolation {
    STORY_BLANK,
    STORY_TOO_LONG,

    /** 짝이 없는 서로게이트처럼 저장할 수 없는 글자가 있다. */
    STORY_MALFORMED,
    PROPOSED_TIME_NOT_HALF_HOUR_UNIT,
    PROPOSED_TIMES_DUPLICATED,
    PLACE_NAME_INVALID,
    PLACE_ADDRESS_INVALID,
    PLACE_MAP_URL_INVALID,
    OPEN_CHAT_URL_INVALID,
    REQUEST_KEY_INVALID,

    /** 직접 입력 사유인데 사유 글이 없거나 공백뿐이다. */
    REJECT_DETAIL_BLANK,
    REJECT_DETAIL_TOO_LONG,
    REJECT_DETAIL_MALFORMED,

    /** 직접 입력이 아닌 사유에 사유 글을 붙였다. */
    REJECT_DETAIL_NOT_ALLOWED,
}
