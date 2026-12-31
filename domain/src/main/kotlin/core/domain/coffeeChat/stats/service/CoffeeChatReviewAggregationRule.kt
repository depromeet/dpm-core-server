package core.domain.coffeeChat.stats.service

import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import java.time.Instant

/**
 * 받은 후기 가운데 무엇을, 언제부터 집계(키워드 건수·한 줄 후기 수)에 넣는지 정하는 규칙.
 * 집계에 넣는 종류와 시점은 이 객체 한 곳에만 둔다.
 *
 * - 종류: 만난 후기([CoffeeChatReviewType.MET])만 넣는다. 노쇼 접수는 넣지 않고, 노쇼의 건수나 여부도 집계 값으로 내보내지 않는다.
 * - 시점(**임시 규칙이다**): 그 약속의 후기 작성 기간이 끝난 뒤의 후기만 넣는다. 작성 기한이 판정 시각과 같으면 끝난 것이다.
 *
 * 시점을 이렇게 잡은 이유: 상대가 쓴 후기의 내용을 언제 공개할지는 아직 정해지지 않았다
 * ([core.domain.coffeeChat.review.service.CoffeeChatReviewVisibilityRule]). 작성 기간 중에 집계 값이 바뀌면
 * 상대가 방금 무엇을 골랐는지를 집계의 변화로 알 수 있고, 그것을 보고 자기 후기를 쓸 수 있다.
 * 기간이 끝난 뒤에만 넣으면 두 참여자 모두 더는 후기를 쓸 수 없는 시점에야 값이 바뀐다.
 * 공개 시점이 정해지면 [isAggregatedAt] 과 [criteriaAt] 을 함께 고친다.
 *
 * 남은 한계(기획에서 정하지 않아 여기서 걸지 않는다)
 * - 받은 후기가 적은 회원은 집계 값만으로 누가 무엇을 골랐는지 짐작할 수 있다. 표본이 적을 때 숨길지 정해야 한다.
 * - 후기 작성 상태 조회는 상대가 노쇼를 접수한 경우도 작성 완료로 준다. 작성 기간이 끝난 뒤에도 받은 후기 수가 늘지 않으면
 *   당사자는 상대가 만난 후기가 아니라 노쇼를 접수했다고 짐작할 수 있다. 두 응답 중 무엇을 어떻게 가릴지 정해야 한다.
 */
object CoffeeChatReviewAggregationRule {
    /** 집계에 넣는 후기 종류. */
    val AGGREGATED_TYPES: Set<CoffeeChatReviewType> = setOf(CoffeeChatReviewType.MET)

    /** 종류가 [type] 이고 약속의 작성 기간이 [period] 인 후기를 [now] 에 집계에 넣는지. */
    fun isAggregatedAt(
        type: CoffeeChatReviewType,
        period: CoffeeChatReviewPeriod,
        now: Instant,
    ): Boolean = type in AGGREGATED_TYPES && period.hasClosedAt(now)

    /**
     * [now] 에 집계에 넣는 후기를 저장소가 한 번의 조회로 고르기 위한 조건. [isAggregatedAt] 과 같은 후기를 고른다.
     * 작성 기간이 끝났는지는 약속 시작 시각의 경계([CoffeeChatReviewPeriod.closedStartCutoffAt])로 바꿔 건다.
     */
    fun criteriaAt(now: Instant): CoffeeChatReviewAggregationCriteria =
        CoffeeChatReviewAggregationCriteria(
            types = AGGREGATED_TYPES,
            confirmedStartBefore = CoffeeChatReviewPeriod.closedStartCutoffAt(now),
        )
}
