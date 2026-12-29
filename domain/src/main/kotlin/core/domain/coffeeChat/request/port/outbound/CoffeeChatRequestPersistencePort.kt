package core.domain.coffeeChat.request.port.outbound

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant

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
     * [now] 시점의 신청 이력 판정에 필요한 신청만 읽는다. 모두 [requesterId] 가 **보낸** 신청이며 기수로 거르지 않는다.
     * 이전 기수에 보낸 신청도 아직 유효하면 대기 한도와 재신청 제한에 들어간다.
     * - 상대와 무관하게, 응답 기한이 [now] 보다 뒤인 대기 신청 전부(대기 한도와 같은 상대 대기 판정)
     * - [targetId] 에게 보낸 신청 중 거절되거나 만료된 지 [reapplyWait] 가 지나지 않은 것(재신청 제한 판정).
     *   응답 기한이 지났는데 상태가 아직 대기로 남아 있는 신청도 그 기한에 만료된 것으로 읽는다.
     * 그보다 오래된 신청과 확정된 신청은 판정에 쓰이지 않으므로 읽지 않는다.
     *
     * [targetId] 가 [requesterId] 에게 보낸 신청은 읽지 않는다. 서로 신청하는 교차 신청을 막을지는 기획에서
     * 아직 정하지 않았고, 정해지면 이 조회의 방향 조건을 바꾼다.
     *
     * @param now 판정 시각. 호출자는 읽은 결과를 같은 시각으로 판정해야 한다. 마이크로초까지만 쓴다
     */
    fun findSentHistory(
        requesterId: MemberId,
        targetId: MemberId,
        now: Instant,
        reapplyWait: Duration,
    ): List<CoffeeChatSentRequest>
}
