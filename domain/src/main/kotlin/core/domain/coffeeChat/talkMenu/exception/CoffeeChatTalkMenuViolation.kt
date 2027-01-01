package core.domain.coffeeChat.talkMenu.exception

/** 토크 메뉴 세트 입력이 어긴 규칙. 호출 측이 오류 코드로 바꾼다. */
enum class CoffeeChatTalkMenuViolation {
    /** 메뉴 개수가 한 세트의 개수와 다르다. */
    COUNT_MISMATCH,

    /** 문구가 비었거나 공백뿐이다. */
    CONTENT_BLANK,

    /** 문구가 저장할 수 있는 길이를 넘는다. */
    CONTENT_TOO_LONG,

    /** 문구에 저장할 수 없는 글자(짝이 없는 서로게이트, 제어 문자)가 있다. */
    CONTENT_MALFORMED,

    /** 한 세트 안에 같은 문구가 두 번 있다. */
    CONTENT_DUPLICATED,
}
