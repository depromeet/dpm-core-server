package core.domain.coffeeChat.stats.port.outbound

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedRequestTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 명함에 붙이는 커피챗 지표의 집계 조회. 읽기만 하고, 저장해 둔 카운터 없이 조회할 때마다 DB 에서 센다.
 *
 * 모든 조회는 호출자의 트랜잭션에 참여한다. 한 응답의 값이 같은 스냅샷에서 나오게 하는 것은 호출자의 몫이다.
 * 조회마다 SQL 은 한 번이고 돌려주는 행 수는 신청·후기의 양과 무관하다.
 * 기수로 거르지 않는다. 이전 기수에 받은 신청과 후기도 그 회원의 것이면 센다.
 * 신청할 때 신청자가, 작성할 때 작성자가 QA 계정이었던 신청과 후기는 모든 조회에서 뺀다. 그 회원이 탈퇴한 뒤에도 같다.
 */
interface CoffeeChatStatsPersistencePort {
    /**
     * [receiverId] 가 **받은** 신청을 (저장된 상태, [now] 에 응답 기한이 지났는지)로 묶어 센다.
     * 그 회원이 보낸 신청은 세지 않는다. 받은 신청이 없으면 빈 리스트다.
     *
     * @param now 판정 시각. 마이크로초까지만 쓴다
     */
    fun tallyReceivedRequests(
        receiverId: MemberId,
        now: Instant,
    ): List<CoffeeChatReceivedRequestTally>

    /**
     * [targetId] 가 상대였던 확정 약속에서 **다른 참여자가 쓴** 후기 가운데 [criteria] 에 맞는 것을 센다.
     * [targetId] 가 쓴 후기는 세지 않는다. 없으면 모든 값이 0 이다.
     */
    fun tallyReceivedReviews(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): CoffeeChatReceivedReviewTally

    /**
     * [tallyReceivedReviews] 와 같은 후기에서 키워드마다 그 키워드를 고른 후기 수.
     * 아무도 고르지 않은 키워드는 결과에 없다.
     */
    fun countReceivedReviewKeywords(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): Map<CoffeeChatReviewKeyword, Long>
}
