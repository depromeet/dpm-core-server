package core.domain.coffeeChat.request.port.outbound

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatRejection
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 신청 저장소.
 *
 * 쓰기와 판정용 조회는 호출자의 트랜잭션 안에서 실행한다. 신청 생성과 응답·철회·열람 기록은 두 당사자의 회원 행을
 * 잠근 뒤에 이 포트를 부르므로, 구현은 별도 트랜잭션을 열지 않고 그 잠금 뒤의 최신 커밋을 읽어야 한다.
 *
 * 상태를 바꾸는 메서드([confirm], [reject], [withdraw], [markFirstViewed])는 모두 조건부 갱신이다.
 * 조건에 맞는 행이 있어 실제로 바뀌었을 때만 true 를 돌려준다. 호출자는 회원 행 잠금 뒤에 다시 읽어 판정한 다음 부르지만,
 * 회원 행을 잠그지 않는 변경(만료 배치 등)과 겹쳐도 이미 끝난 신청을 덮어쓰지 않도록 저장소에서도 한 번 더 막는다.
 * 트랜잭션 밖에서 부르면 예외가 난다.
 *
 * 거절 사유는 [reject] 로 저장만 한다. 어떤 조회도 사유를 돌려주지 않는다.
 */
interface CoffeeChatRequestPersistencePort {
    /** 신청과 최초 회차를 함께 저장하고 ID 가 채워진 신청을 돌려준다. 트랜잭션 밖에서 부르면 예외가 난다. */
    fun save(request: CoffeeChatRequest): CoffeeChatRequest

    /** 신청 한 건. 지금 상태와 무관하게 찾는다. 없으면(영구 삭제된 회원의 신청 포함) null. */
    fun findById(id: CoffeeChatRequestId): CoffeeChatRequest?

    /** [ids] 에 해당하는 신청을 한 번의 조회로 읽는다. 없는 ID 는 결과에서 빠진다. 순서는 정해져 있지 않다. */
    fun findAllByIds(ids: Collection<CoffeeChatRequestId>): List<CoffeeChatRequest>

    /**
     * [memberIds] 중 한 명이라도 신청자나 받은 회원으로 낀 확정(CONFIRMED) 약속의 시작 시각.
     * 시작 시각이 [from] 이상 [to] 이하인 것만 읽는다. 범위는 충돌 규칙
     * ([core.domain.coffeeChat.request.service.CoffeeChatAppointmentConflictRule])이 정한다.
     */
    fun findConfirmedStartAts(
        memberIds: Collection<MemberId>,
        from: Instant,
        to: Instant,
    ): List<Instant>

    /**
     * 응답을 기다리는 신청을 [confirmedStartAt] 에 만나는 약속으로 확정한다.
     * 상태가 PENDING 이고 지금 회차가 [roundNo] 이며 응답 기한이 [now] 보다 뒤일 때만 바꾼다.
     */
    fun confirm(
        id: CoffeeChatRequestId,
        roundNo: Int,
        confirmedStartAt: Instant,
        now: Instant,
    ): Boolean

    /** 응답을 기다리는 신청을 거절로 바꾸고 사유를 저장한다. 조건은 [confirm] 과 같다. */
    fun reject(
        id: CoffeeChatRequestId,
        roundNo: Int,
        rejection: CoffeeChatRejection,
        now: Instant,
    ): Boolean

    /** 응답을 기다리는 신청을 철회로 바꾼다. 상태가 PENDING 이고 응답 기한이 [now] 보다 뒤일 때만 바꾼다. 회차는 보지 않는다. */
    fun withdraw(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean

    /**
     * 받은 회원의 최초 열람 시각을 남긴다. 상태가 PENDING 이고 응답 기한이 [now] 보다 뒤이며
     * 아직 열람 시각이 없을 때만 바꾼다. 이미 남은 열람 시각은 덮어쓰지 않는다.
     */
    fun markFirstViewed(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean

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
