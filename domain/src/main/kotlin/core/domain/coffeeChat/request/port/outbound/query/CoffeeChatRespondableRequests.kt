package core.domain.coffeeChat.request.port.outbound.query

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId

/**
 * 지금 내가 응답할 신청의 요약. 응답을 기다리는 신청(저장 상태가 대기이고 응답 기한이 지나지 않음) 중
 * 지금 회차의 응답자가 나인 것이다.
 *
 * @property count 건수
 * @property firstRequestId 그중 신청 ID 가 가장 작은 것. 한 건도 없으면 null
 */
data class CoffeeChatRespondableRequests(
    val count: Long,
    val firstRequestId: CoffeeChatRequestId?,
) {
    /** 응답할 신청이 정확히 한 건일 때만 그 신청의 ID. 한 건도 없거나 두 건 이상이면 null 이다. */
    val soleRequestId: CoffeeChatRequestId?
        get() = firstRequestId.takeIf { count == 1L }
}
