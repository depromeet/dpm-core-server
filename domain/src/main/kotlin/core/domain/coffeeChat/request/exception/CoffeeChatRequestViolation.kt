package core.domain.coffeeChat.request.exception

/** 신청 입력이 어긴 규칙. application 레이어가 오류 코드로 바꾼다. */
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
}
