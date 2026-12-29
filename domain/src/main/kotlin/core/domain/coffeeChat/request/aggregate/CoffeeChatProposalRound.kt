package core.domain.coffeeChat.request.aggregate

import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 한 신청 안에서 오간 일정 제안 한 회차.
 *
 * 최초 신청이 1회차다. 상대가 다른 일정을 되제안하면 회차 번호가 하나 늘고 제안자와 응답자가 서로 바뀐다.
 * 되제안 기능은 아직 없어 지금은 모든 신청이 1회차뿐이다. 수락·거절은 회차의 응답자와 후보 일시를 기준으로 판정하므로
 * 되제안이 생겨도 새 회차를 한 행 더하고 신청의 현재 회차 번호·기한을 바꾸면 같은 판정이 그대로 통한다.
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
    /** 이 회차의 후보 일시 두 개. 제안자가 보낸 순서다. */
    val proposedTimes: List<Instant> get() = listOf(firstProposedAt, secondProposedAt)

    /** [startAt] 이 이 회차의 후보 일시인지. 다른 회차의 후보나 임의의 시각으로는 수락할 수 없다. */
    fun offers(startAt: Instant): Boolean = startAt == firstProposedAt || startAt == secondProposedAt

    companion object {
        const val FIRST_ROUND_NO = 1
    }
}
