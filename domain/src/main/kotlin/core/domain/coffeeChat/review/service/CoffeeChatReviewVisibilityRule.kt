package core.domain.coffeeChat.review.service

import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.member.vo.MemberId

/**
 * 후기의 내용(만남 여부·키워드·한 줄 후기)을 누가 볼 수 있는지 정하는 규칙. 내용의 공개 여부는 이 규칙 한 곳에서만 정한다.
 *
 * 지금 규칙: 내용은 작성자 본인만 본다. **상대가 쓴 후기의 내용은 공개하지 않는다.**
 * 상대에게는 그 후기의 작성 상태와 작성 시각만 알려 준다(상태와 시각은 이 규칙의 대상이 아니다).
 *
 * 공개 시점이 정해지면 바꿀 지점
 * - 상대가 쓴 후기의 내용을 언제 보여 줄지(양쪽이 모두 쓴 뒤 / 작성 기한이 끝난 뒤 / 쓰자마자)는 아직 정해지지 않았다.
 *   정해지면 [canViewContent] 가 판정에 필요한 값(두 참여자의 작성 여부, 작성 기간, 판정 시각)을 더 받아 그 조건을 여기에 넣는다.
 * - 노쇼 접수를 상대에게 보여 줄지도 같은 결정에 묶여 있다. 정해지기 전에는 만난 후기와 똑같이 감춘다.
 * - 이 규칙을 바꾸는 것만으로는 상대 후기의 내용이 응답에 나가지 않는다. 작성 상태 응답의 상대 후기에는 내용 필드가 없다.
 *   공개하기로 하면 응답에 필드를 더하고, 그 값은 [core.domain.coffeeChat.review.aggregate.CoffeeChatReviewBoard] 를 거쳐
 *   이 규칙을 통과한 내용만 담는다.
 */
object CoffeeChatReviewVisibilityRule {
    /** [viewerId] 가 [review] 의 내용을 볼 수 있는지. */
    fun canViewContent(
        viewerId: MemberId,
        review: CoffeeChatReview,
    ): Boolean = review.writerId == viewerId
}
