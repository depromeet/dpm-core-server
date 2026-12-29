package core.domain.coffeeChat.review.aggregate

import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.service.CoffeeChatReviewVisibilityRule
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 확정된 약속 한 건의 후기 현황을 참여자 한 명([viewerId])의 눈으로 본 것.
 *
 * 내 후기([mine])와 상대 후기([counterpart])의 작성 상태를 따로 판정한다. 한쪽이 썼는지는 다른 쪽의 상태에 영향을 주지 않는다.
 * 후기의 내용은 [visibleContentOf] 로만 꺼낸다. 볼 수 없는 내용은 null 이다.
 * [reviews] 에는 그 약속의 후기만 넘긴다. 두 참여자의 것이 아닌 후기는 무시한다.
 */
class CoffeeChatReviewBoard(
    val viewerId: MemberId,
    counterpartId: MemberId,
    val period: CoffeeChatReviewPeriod,
    reviews: List<CoffeeChatReview>,
) {
    /** 내가 쓴 후기. 아직 쓰지 않았으면 null. */
    val mine: CoffeeChatReview? = reviews.firstOrNull { it.writerId == viewerId }

    /** 상대가 나에 대해 쓴 후기. 아직 쓰지 않았으면 null. 내용은 [visibleContentOf] 를 거쳐야 한다. */
    val counterpart: CoffeeChatReview? = reviews.firstOrNull { it.writerId == counterpartId }

    init {
        require(viewerId != counterpartId) { "viewer and counterpart must differ" }
    }

    fun myStatusAt(now: Instant): CoffeeChatReviewStatus = CoffeeChatReviewStatus.of(mine != null, period, now)

    fun counterpartStatusAt(now: Instant): CoffeeChatReviewStatus =
        CoffeeChatReviewStatus.of(counterpart != null, period, now)

    /** [now] 에 내가 후기를 쓸 수 있는지. 아직 쓰지 않았고 작성 기간 안이어야 한다. */
    fun canWriteAt(now: Instant): Boolean = mine == null && period.isOpenAt(now)

    /** 보는 회원에게 공개되는 [review] 의 내용. 공개되지 않으면 null 이다([CoffeeChatReviewVisibilityRule]). */
    fun visibleContentOf(review: CoffeeChatReview): CoffeeChatReviewContent? =
        review.content.takeIf { CoffeeChatReviewVisibilityRule.canViewContent(viewerId, review) }
}
