package core.domain.coffeeChat.review.exception

/**
 * 후기 입력 규칙 위반. 도메인은 application 예외를 참조하지 않으므로 호출 측이 오류 코드로 바꾼다.
 * 메시지에는 어긴 규칙의 이름만 담는다. 입력값(키워드, 한 줄 후기)은 로그에 남지 않도록 넣지 않는다.
 */
class InvalidCoffeeChatReviewException(
    val violation: CoffeeChatReviewViolation,
) : RuntimeException("invalid coffee chat review: $violation")
