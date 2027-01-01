package core.domain.coffeeChat.stats.port.outbound.query

import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import java.time.Instant

/**
 * 받은 후기 집계에 넣을 후기의 조건. 값은 [core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule] 만 만든다.
 * 저장소는 이 조건을 그대로 SQL 에 건다.
 *
 * @property types 집계에 넣는 후기 종류
 * @property confirmedStartBefore 약속 시작 시각이 이 값보다 앞인 약속의 후기만 넣는다(이 시각은 들지 않는다)
 */
data class CoffeeChatReviewAggregationCriteria(
    val types: Set<CoffeeChatReviewType>,
    val confirmedStartBefore: Instant,
)
