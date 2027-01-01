package core.domain.coffeeChat.home.enums

/**
 * 커피챗 홈 상단에 보여 줄 카드의 유형. 응답에 이름 그대로 내려간다.
 * 어느 유형인지는 [core.domain.coffeeChat.home.service.CoffeeChatHomeCardRule] 이 정한다.
 * 값이 늘어날 수 있으므로 응답을 받는 쪽은 모르는 값을 만나도 실패하지 않아야 한다.
 */
enum class CoffeeChatHomeCardType {
    /** 다가오는 확정 약속이 있다. */
    UPCOMING_APPOINTMENT,

    /** 다가오는 확정 약속은 없고, 내가 응답할 받은 신청이 있다. */
    RESPONSE_NEEDED,

    /** 위 둘이 없고 커피챗이 닫혀 있다. 열어두기를 안내한다. */
    OPEN_GUIDE,

    /** 위 둘이 없고 커피챗이 열려 있다. 먼저 신청하기를 안내한다. */
    REQUEST_GUIDE,
}
