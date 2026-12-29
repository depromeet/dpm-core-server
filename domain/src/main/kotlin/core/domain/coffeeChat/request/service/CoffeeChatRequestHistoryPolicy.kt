package core.domain.coffeeChat.request.service

import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant

/**
 * 신청자가 보낸 신청 이력으로 새 신청을 막을지 판정한다. 기수로 나누지 않는다. 이전 기수에 보낸 신청도 같은 규칙으로 센다.
 *
 * 판정 순서(앞에서 걸리면 뒤는 보지 않는다). 이 상대에 대한 사유를 먼저 돌려줘 명함 화면이 더 구체적인 이유를 보여 주게 한다.
 * 1. 같은 상대에게 보낸 신청이 아직 응답을 기다림 → [CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET]
 * 2. 같은 상대에게 보낸 신청이 거절·만료된 뒤 [REAPPLY_WAIT] 가 지나지 않음
 *    → [CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN] 과 재신청 가능 시각
 * 3. 응답을 기다리는 보낸 신청이 [MAX_SENT_PENDING] 건 이상
 *    → [CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED]
 *
 * 응답 기한이 지난 대기 신청은 만료된 것으로 센다. 그래서 대기 건수에서 빠지고, 그 기한부터 재신청 제한이 시작된다.
 * 재신청 제한은 거절과 만료에만 건다. 신청자가 응답 전에 거둔 신청(철회)에는 걸지 않고, 대기 건수에서도 뺀다.
 * 확정된 약속의 취소 뒤 제한은 기획에서 정하지 않았으므로 걸지 않는다.
 * 상대가 나에게 보낸 신청(교차 신청)은 이 판정에 들어오지 않는다(저장소 조회가 보낸 신청만 읽는다).
 */
object CoffeeChatRequestHistoryPolicy {
    /** 한 회원이 동시에 응답을 기다릴 수 있는 보낸 신청 수. */
    const val MAX_SENT_PENDING = 3

    /**
     * 거절·만료 뒤 같은 상대에게 다시 신청하려면 기다려야 하는 기간.
     * 날짜 경계로 맞추지 않고 거절·만료 시각에 그대로 더한다. 그 시각이 된 순간부터 다시 신청할 수 있다.
     */
    val REAPPLY_WAIT: Duration = Duration.ofDays(7)

    fun judge(
        sentRequests: List<CoffeeChatSentRequest>,
        targetId: MemberId,
        now: Instant,
    ): CoffeeChatRequestEligibility {
        val toTarget = sentRequests.filter { it.receiverId == targetId }
        if (toTarget.any { it.isPendingAt(now) }) {
            return CoffeeChatRequestEligibility.blocked(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        }
        val reapplyAvailableAt = toTarget.mapNotNull { reapplyAvailableAt(it, now) }.maxOrNull()
        if (reapplyAvailableAt != null && now.isBefore(reapplyAvailableAt)) {
            return CoffeeChatRequestEligibility.blocked(
                CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN,
                reapplyAvailableAt,
            )
        }
        if (sentRequests.count { it.isPendingAt(now) } >= MAX_SENT_PENDING) {
            return CoffeeChatRequestEligibility.blocked(CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED)
        }
        return CoffeeChatRequestEligibility.requestable()
    }

    /**
     * 보낸 신청 [sentRequest] 한 건이 거는 재신청 제한이 풀리는 시각. 거절은 거절된 시각, 만료는 응답 기한에
     * [REAPPLY_WAIT] 를 더한 값이다. 제한을 걸지 않는 신청(대기, 확정, 철회)은 null 이다.
     * 이미 지난 시각도 그대로 돌려준다. 지금 제한 중인지는 호출자가 [now] 와 비교해 판단한다.
     */
    fun reapplyAvailableAt(
        sentRequest: CoffeeChatSentRequest,
        now: Instant,
    ): Instant? = sentRequest.closedAt(now)?.plus(REAPPLY_WAIT)
}
