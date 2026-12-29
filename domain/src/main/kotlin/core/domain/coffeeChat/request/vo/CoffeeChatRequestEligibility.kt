package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import java.time.Instant

/**
 * 한 회원이 다른 회원에게 지금 커피챗을 신청할 수 있는지에 대한 판정 결과.
 *
 * - 신청할 수 있으면 [blockReason] 과 [reapplyAvailableAt] 이 모두 null 이다.
 * - 신청할 수 없으면 [blockReason] 에 이유가 담긴다.
 * - [reapplyAvailableAt] 은 시간이 지나면 풀리는 제한일 때만 값이 있다. 그런 제한(거절·만료 후 재신청 대기)은
 *   신청 생성(#858)에서 연결하므로 그 전에는 항상 null 이다.
 */
class CoffeeChatRequestEligibility private constructor(
    val blockReason: CoffeeChatRequestBlockReason?,
    val reapplyAvailableAt: Instant?,
) {
    val isRequestable: Boolean
        get() = blockReason == null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CoffeeChatRequestEligibility) return false
        return blockReason == other.blockReason && reapplyAvailableAt == other.reapplyAvailableAt
    }

    override fun hashCode(): Int = 31 * (blockReason?.hashCode() ?: 0) + (reapplyAvailableAt?.hashCode() ?: 0)

    override fun toString(): String =
        "CoffeeChatRequestEligibility(blockReason=$blockReason, reapplyAvailableAt=$reapplyAvailableAt)"

    companion object {
        private val REQUESTABLE = CoffeeChatRequestEligibility(null, null)

        fun requestable(): CoffeeChatRequestEligibility = REQUESTABLE

        fun blocked(
            reason: CoffeeChatRequestBlockReason,
            reapplyAvailableAt: Instant? = null,
        ): CoffeeChatRequestEligibility = CoffeeChatRequestEligibility(reason, reapplyAvailableAt)
    }
}
