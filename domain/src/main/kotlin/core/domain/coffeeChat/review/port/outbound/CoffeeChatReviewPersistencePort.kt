package core.domain.coffeeChat.review.port.outbound

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview

/**
 * 커피챗 후기 저장소. 후기는 약속(신청)과 작성자마다 한 건이고, 한 번 저장하면 고치거나 지우지 않는다.
 * (회원을 영구 삭제할 때만 그 회원이 낀 신청의 후기를 신청보다 먼저 지운다. 그 경로는 이 포트 밖에 있다.)
 *
 * [save] 는 호출자가 두 당사자의 회원 행을 잠근 트랜잭션 안에서 부른다. 트랜잭션 밖에서 부르면 예외가 난다.
 * 조회는 호출자의 트랜잭션에 그대로 참여해 그 잠금 뒤의 최신 커밋을 읽는다.
 */
interface CoffeeChatReviewPersistencePort {
    /**
     * 후기와 키워드를 함께 저장하고 ID 가 채워진 후기를 돌려준다.
     * 같은 약속에 같은 작성자의 후기가 이미 있으면(유니크 키) 아무것도 저장하지 않고 null 을 돌려준다.
     * 이때 호출한 트랜잭션은 깨지지 않는다.
     */
    fun save(review: CoffeeChatReview): CoffeeChatReview?

    /** [requestId] 약속에 남은 후기 전부(많아야 두 참여자의 두 건). 순서는 정해져 있지 않다. */
    fun findAllByRequestId(requestId: CoffeeChatRequestId): List<CoffeeChatReview>
}
