package core.domain.coffeeChat.request.port.outbound.query

/**
 * 응답을 기다리는 내 신청의 방향별 건수. 한 신청은 받은 신청이거나 보낸 신청 중 하나다.
 *
 * @property received 내가 받은 신청 수
 * @property sent 내가 보낸 신청 수
 */
data class CoffeeChatPendingRequestCounts(
    val received: Long,
    val sent: Long,
) {
    /** 받은 신청과 보낸 신청을 합한 수. */
    val all: Long get() = received + sent
}
