package core.domain.coffeeChat.request.exception

/**
 * 신청 입력 규칙 위반. 도메인은 application 예외를 참조하지 않으므로 호출 측이 오류 코드로 바꾼다.
 * 메시지에는 어긴 규칙의 이름만 담는다. 입력값(이야기, 링크)은 로그에 남지 않도록 넣지 않는다.
 */
class InvalidCoffeeChatRequestException(
    val violation: CoffeeChatRequestViolation,
) : RuntimeException("invalid coffee chat request: $violation")
