package core.domain.coffeeChat.request.enums

/**
 * 신청의 당사자가 지금 할 수 있는 행동. 상세 조회와 신청함 목록, 알림함에 이름 그대로 내려간다.
 * 다른 시간 제안(역제안)과 확정된 약속의 취소는 아직 없다. 생기면 여기에 값을 더한다.
 */
enum class CoffeeChatRequestAction {
    /** 지금 회차의 후보 일시 중 하나를 골라 확정한다. 지금 회차의 응답자만 할 수 있다. */
    ACCEPT,

    /** 거절한다. 지금 회차의 응답자만 할 수 있다. */
    REJECT,

    /** 응답을 받기 전에 신청을 거둔다. 처음 신청한 회원만 할 수 있다. */
    WITHDRAW,

    /**
     * 응답할 회원을 직접 콕 찌른다. 처음 신청한 회원이 신청 후 48시간이 지난 뒤 회차마다 한 번만 할 수 있다.
     * 찌른 기록은 신청 객체 밖에 있어 [core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy.availableActions] 가 더한다.
     */
    NUDGE,
}
