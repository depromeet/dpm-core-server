package core.domain.coffeeChat.request.port.outbound

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

/**
 * 커피챗 신청 저장소.
 *
 * 쓰기와 판정용 조회는 호출자의 트랜잭션 안에서 실행한다. 신청 생성은 신청자와 상대의 회원 행을 잠근 뒤에
 * 이 포트를 부르므로, 구현은 별도 트랜잭션을 열지 않고 그 잠금 뒤의 최신 커밋을 읽어야 한다.
 */
interface CoffeeChatRequestPersistencePort {
    /** 신청과 최초 회차를 함께 저장하고 ID 가 채워진 신청을 돌려준다. 트랜잭션 밖에서 부르면 예외가 난다. */
    fun save(request: CoffeeChatRequest): CoffeeChatRequest

    /** [requesterId] 가 [requestKey] 로 만든 신청. 지금 상태와 무관하게 찾는다. 없으면 null. */
    fun findByRequesterIdAndRequestKey(
        requesterId: MemberId,
        requestKey: CoffeeChatRequestKey,
    ): CoffeeChatRequest?

    /**
     * 신청 이력 판정에 필요한 신청만 읽는다. 모두 [requesterId] 가 [cohortId] 기수에 **보낸** 신청이다.
     * - 상대와 무관하게, 저장된 상태가 대기인 신청 전부(대기 한도 판정)
     * - [targetId] 에게 보낸 신청 중 거절·만료된 것(재신청 제한 판정)
     *
     * [targetId] 가 [requesterId] 에게 보낸 신청은 읽지 않는다. 서로 신청하는 교차 신청을 막을지는 기획에서
     * 아직 정하지 않았고, 정해지면 이 조회의 방향 조건을 바꾼다.
     */
    fun findSentHistory(
        requesterId: MemberId,
        cohortId: CohortId,
        targetId: MemberId,
    ): List<CoffeeChatSentRequest>
}
