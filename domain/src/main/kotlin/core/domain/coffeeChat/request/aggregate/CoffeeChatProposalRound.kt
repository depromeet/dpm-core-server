package core.domain.coffeeChat.request.aggregate

import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 한 신청 안에서 오간 일정 제안 한 회차.
 *
 * 최초 신청이 1회차다. 상대가 다른 일정을 되제안하면 회차 번호가 하나 늘고 제안자와 응답자가 서로 바뀐다(#859).
 * 지난 회차는 지우거나 고치지 않고 남겨 누가 언제 무엇을 제안했는지 알 수 있게 한다.
 *
 * @property proposerId 이 회차의 일정을 제안한 회원
 * @property responderId 이 회차에 응답해야 하는 회원
 * @property firstProposedAt 후보 일시(커피챗 시작 시각). 제안자가 보낸 순서 그대로다
 * @property responseDueAt 응답자가 이 시각 전까지 응답해야 한다. 이 시각부터는 만료로 본다
 */
data class CoffeeChatProposalRound(
    val roundNo: Int,
    val proposerId: MemberId,
    val responderId: MemberId,
    val firstProposedAt: Instant,
    val secondProposedAt: Instant,
    val responseDueAt: Instant,
) {
    companion object {
        const val FIRST_ROUND_NO = 1
    }
}
