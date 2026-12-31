package core.domain.coffeeChat.stats.service

import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import java.time.Instant

/**
 * 받은 후기 가운데 무엇을, 언제부터 집계(후기 수·키워드 건수)에 넣는지와 그 집계를 언제 공개하는지 정하는 규칙.
 * 집계에 넣는 종류와 시점, 공개 기준은 이 객체 한 곳에만 둔다.
 *
 * - 종류: 만난 후기([CoffeeChatReviewType.MET])만 넣는다. 노쇼 접수는 넣지 않고, 노쇼의 건수나 여부도 집계 값으로 내보내지 않는다.
 * - 시점: 그 약속의 후기 작성 기간이 끝난 뒤의 후기만 넣는다. 작성 기한이 판정 시각과 같으면 끝난 것이다.
 * - 공개: 집계에 든 후기를 쓴 서로 다른 작성자가 [MIN_DISCLOSED_WRITERS]명 이상일 때만 공개한다([isDisclosed]).
 *   같은 사람이 여러 건을 써도 작성자는 1명이다. 모자라면 키워드뿐 아니라 후기 수와 작성자 수도 내보내지 않는다.
 *   받은 후기가 0명·1명·2명의 것일 때 응답이 모두 같아, 공개되지 않는 이유로 몇 명이 썼는지 알 수 없다.
 * - 한 줄 후기: 본문이 있는 후기의 수와 그 작성자 수는 세지도, 내보내지도 않는다. 한 줄 요약을 만들게 되면 이 기준을 그대로 쓰지 말고
 *   본문을 쓴 서로 다른 작성자가 [MIN_DISCLOSED_WRITERS]명 이상인지를 따로 판정해야 한다.
 *
 * 작성 기간 중에 집계 값이 바뀌면 상대가 방금 무엇을 골랐는지를 집계의 변화로 알 수 있고, 그것을 보고 자기 후기를 쓸 수 있다.
 * 기간이 끝난 뒤에만 넣으면 두 참여자 모두 더는 후기를 쓸 수 없는 시점에야 값이 바뀐다.
 * 후기 한 건의 내용을 상대에게 언제 보여 줄지는 다른 결정이다([core.domain.coffeeChat.review.service.CoffeeChatReviewVisibilityRule]).
 *
 * 남은 한계: 공개된 뒤에는 자기 약속과 맞춰 보아 다음을 짐작할 수 있다. 막으려면 건수를 정확히 주지 않거나 갱신을 모아서 해야 한다.
 * - 값이 바뀐 날 작성 기간이 끝난 약속이 하나뿐이면 그 상대가 만남 후기를 썼고, 늘어난 키워드가 그 상대가 고른 것이다.
 * - 작성 기간이 끝난 약속의 수와 후기 수가 같으면 상대 모두가 만남 후기를 썼다.
 * 후기 수가 약속 수보다 적거나 그대로일 때는 노쇼 접수와 미작성이 구분되지 않는다.
 */
object CoffeeChatReviewAggregationRule {
    /** 집계에 넣는 후기 종류. */
    val AGGREGATED_TYPES: Set<CoffeeChatReviewType> = setOf(CoffeeChatReviewType.MET)

    /** 집계를 공개하는 데 필요한 서로 다른 작성자 수. */
    const val MIN_DISCLOSED_WRITERS = 3L

    /** 집계에 든 후기 [tally] 를 공개하는지. 한 줄 후기를 남겼는지와 무관하게 후기를 쓴 작성자 수로 판정한다. */
    fun isDisclosed(tally: CoffeeChatReceivedReviewTally): Boolean = tally.writerCount >= MIN_DISCLOSED_WRITERS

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
