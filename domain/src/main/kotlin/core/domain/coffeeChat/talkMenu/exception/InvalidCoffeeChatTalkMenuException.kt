package core.domain.coffeeChat.talkMenu.exception

/**
 * 토크 메뉴 세트 입력 규칙 위반. 도메인은 application 예외를 참조하지 않으므로 호출 측이 오류 코드로 바꾼다.
 * 메시지에는 어긴 규칙의 이름만 담는다.
 */
class InvalidCoffeeChatTalkMenuException(
    val violation: CoffeeChatTalkMenuViolation,
) : RuntimeException("invalid coffee chat talk menu: $violation")
