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
 * 내 후기([mine])만 꺼낼 수 있다. 상대가 썼는지, 언제 썼는지, 노쇼를 접수했는지는 보는 회원에게 알려 주지 않는 값이라
 * 이 객체에 꺼내는 길을 두지 않는다. 상대의 후기가 있든 없든 여기서 나오는 값은 모두 같다.
 * 후기의 내용은 [visibleContentOf] 로만 꺼낸다. 볼 수 없는 내용은 null 이다.
 * [reviews] 에는 그 약속의 후기만 넘긴다.
 */
class CoffeeChatReviewBoard(
    val viewerId: MemberId,
    val period: CoffeeChatReviewPeriod,
    reviews: List<CoffeeChatReview>,
) {
    /** 내가 쓴 후기. 아직 쓰지 않았으면 null. */
    val mine: CoffeeChatReview? = reviews.firstOrNull { it.writerId == viewerId }

    fun myStatusAt(now: Instant): CoffeeChatReviewStatus = CoffeeChatReviewStatus.of(mine != null, period, now)

    /** [now] 에 내가 후기를 쓸 수 있는지. 아직 쓰지 않았고 작성 기간 안이어야 한다. */
    fun canWriteAt(now: Instant): Boolean = mine == null && period.isOpenAt(now)

    /** 보는 회원에게 공개되는 [review] 의 내용. 공개되지 않으면 null 이다([CoffeeChatReviewVisibilityRule]). */
    fun visibleContentOf(review: CoffeeChatReview): CoffeeChatReviewContent? =
        review.content.takeIf { CoffeeChatReviewVisibilityRule.canViewContent(viewerId, review) }
}
