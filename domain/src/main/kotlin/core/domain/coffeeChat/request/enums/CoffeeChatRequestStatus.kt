package core.domain.coffeeChat.request.enums

/**
 * 커피챗 신청의 상태. DB 에는 이름 그대로 문자열로 저장한다.
 *
 * 신청 생성(#858)은 [PENDING] 만 만든다. [REJECTED]·[EXPIRED] 는 재신청 제한(7일) 판정에 필요해서,
 * [CONFIRMED] 는 같은 요청 키 재전송이 상태가 바뀐 신청을 그대로 돌려줄 수 있어야 해서 함께 정의한다.
 * 이 세 상태로 바꾸는 동작과 취소 같은 나머지 상태는 응답·만료 처리(#859)에서 더한다.
 */
enum class CoffeeChatRequestStatus {
    /** 상대의 응답을 기다린다. 응답 기한이 지나면 상태를 바꾸는 배치가 돌기 전이라도 만료로 본다. */
    PENDING,

    /** 두 사람이 일정을 확정했다. */
    CONFIRMED,

    /** 상대가 거절했다. */
    REJECTED,

    /** 응답 기한까지 응답이 없었다. */
    EXPIRED,
}
