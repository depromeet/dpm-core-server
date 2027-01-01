package core.domain.coffeeChat.request.port.outbound.query

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 신청 이력 판정에 쓰는, 신청자가 보낸 신청 한 건의 요약.
 *
 * 응답 기한이 지난 대기 신청은 상태를 바꾸는 배치가 돌기 전이라도 만료된 것으로 다룬다.
 * 그래서 저장된 상태를 그대로 쓰지 않고 [isPendingAt] 과 [closedAt] 으로 판정 시각 기준의 상태를 묻는다.
 *
 * @property statusChangedAt 지금 상태가 된 시각
 * @property responseDueAt 지금 응답을 기다리는 회차의 응답 기한
 */
data class CoffeeChatSentRequest(
    val receiverId: MemberId,
    val status: CoffeeChatRequestStatus,
    val statusChangedAt: Instant,
    val responseDueAt: Instant,
) {
    /** [now] 에 아직 응답을 기다리는 신청인지. 응답 기한이 된 순간부터는 대기가 아니다. */
    fun isPendingAt(now: Instant): Boolean = status == CoffeeChatRequestStatus.PENDING && now.isBefore(responseDueAt)

    /**
     * 재신청 제한을 세기 시작하는 시각. 거절은 거절된 시각, 만료는 응답 기한이다.
     * 만료를 응답 기한으로 세는 것은 상태를 바꾸는 배치가 늦게 돌아도 제한 기간이 늘어나지 않게 하기 위해서다.
     * 대기 중이거나 확정된 신청, 신청자가 거둔 신청은 재신청 제한의 대상이 아니므로 null 이다.
     */
    fun closedAt(now: Instant): Instant? =
        when (status) {
            CoffeeChatRequestStatus.REJECTED -> statusChangedAt
            CoffeeChatRequestStatus.EXPIRED -> responseDueAt
            CoffeeChatRequestStatus.PENDING -> responseDueAt.takeUnless { now.isBefore(it) }
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.WITHDRAWN,
            -> null
        }
}
