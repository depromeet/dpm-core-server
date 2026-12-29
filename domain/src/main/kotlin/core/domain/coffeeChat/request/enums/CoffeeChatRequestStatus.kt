package core.domain.coffeeChat.request.enums

/**
 * 커피챗 신청의 상태. DB 에는 이름 그대로 문자열로 저장한다.
 *
 * 신청 생성은 [PENDING] 만 만든다. 응답자가 수락하면 [CONFIRMED], 거절하면 [REJECTED], 신청자가 거두면 [WITHDRAWN] 이 된다.
 * [EXPIRED] 로 실제로 바꾸는 일은 만료 배치(#860)가 한다. 그 전에도 응답 기한이 지난 대기 신청은 만료로 다룬다.
 * 확정된 약속의 취소와 만남 완료는 아직 없다. 생기면 [WITHDRAWN] 과 구분되는 상태를 여기에 더한다.
 */
enum class CoffeeChatRequestStatus {
    /** 응답을 기다린다. 응답 기한이 지나면 상태를 바꾸는 배치가 돌기 전이라도 만료로 본다. */
    PENDING,

    /** 두 사람이 일정을 확정했다. */
    CONFIRMED,

    /** 응답자가 거절했다. */
    REJECTED,

    /** 응답 기한까지 응답이 없었다. */
    EXPIRED,

    /**
     * 신청자가 응답을 받기 전에 신청을 거뒀다. 확정된 약속을 취소한 것과는 다른 상태다.
     * 재신청 제한(7일)을 걸지 않고, 보낸 대기 신청 수에서도 빠진다.
     */
    WITHDRAWN,
}
