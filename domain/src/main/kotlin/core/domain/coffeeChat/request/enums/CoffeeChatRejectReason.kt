package core.domain.coffeeChat.request.enums

/**
 * 신청을 거절하는 사유. DB 에는 이름 그대로 저장한다.
 * 운영 확인용으로만 남기는 값이라 신청자를 포함해 어떤 응답과 알림에도 넣지 않는다.
 */
enum class CoffeeChatRejectReason {
    /** 제안된 일정이 맞지 않는다. */
    SCHEDULE_MISMATCH,

    /** 지금은 시간을 낼 여유가 없다. */
    NO_CAPACITY,

    /** 이야기하려는 주제가 관심사와 다르다. */
    DIFFERENT_INTEREST,

    /** 직접 입력. 이 값일 때만 사유 글을 함께 받는다. */
    CUSTOM,
}
