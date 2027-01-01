package core.domain.coffeeChat.setting.exception

/** 가능한 시간 입력 규칙 위반. 도메인은 application 예외를 참조하지 않으므로 호출 측이 오류 코드로 바꾼다. */
class InvalidCoffeeChatAvailableTimeException(
    val violation: CoffeeChatAvailableTimeViolation,
) : RuntimeException("invalid coffee chat available time: $violation")
