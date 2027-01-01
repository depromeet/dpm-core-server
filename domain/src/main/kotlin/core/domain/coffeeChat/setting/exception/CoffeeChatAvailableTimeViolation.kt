package core.domain.coffeeChat.setting.exception

/** 가능한 시간 입력이 어긴 규칙. application 레이어가 오류 코드로 바꾼다. */
enum class CoffeeChatAvailableTimeViolation {
    EMPTY_DAYS,
    MINUTE_OUT_OF_RANGE,
    NOT_HALF_HOUR_UNIT,
    REVERSED,
    MEMO_TOO_LONG,
    TOO_MANY,
    OVERLAPPED,
}
