package core.domain.coffeeChat.request.port.outbound

import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatPastAppointmentCounts
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatPendingRequestCounts
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatRespondableRequests
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatTeamCounterpart
import core.domain.coffeeChat.request.vo.CoffeeChatHistoryMonth
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 내 커피챗 목록(예정된 약속, 신청함, 히스토리) 조회 전용 포트. 쓰기는 없다.
 *
 * 모든 조회의 대상은 [memberId] 가 신청자이거나 받은 회원인 신청이다. 다른 회원끼리의 신청은 어떤 조회에도 들어오지 않는다.
 * 기수로 거르지 않는다. 이전 기수에 주고받은 신청도 내 기록이다.
 *
 * 목록 조회는 페이지에 들어갈 신청의 위치([CoffeeChatMyRequestKey])만 돌려준다. 신청의 내용은 호출자가
 * [CoffeeChatRequestPersistencePort.findAllByIds] 로 한 번에 읽고, 상대의 표시 정보는 [findCounterparts] 로 한 번에 읽는다.
 * 목록과 건수는 같은 조건을 쓴다. 호출자는 한 요청 안에서 같은 판정 시각을 넘겨야 한다.
 *
 * 구현은 별도 트랜잭션을 열지 않고 호출자의 읽기 전용 트랜잭션에 참여한다. 시각은 마이크로초까지만 비교한다.
 */
interface CoffeeChatMyRequestPersistencePort {
    /**
     * 확정된 약속 중 시작 시각이 [startAfter] 보다 뒤인 것(예정된 약속)의 건수.
     * [startAfter] 는 [core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule.pastUntil] 의 값이다.
     */
    fun countUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
    ): Long

    /**
     * 예정된 약속을 시작 시각이 이른 순(같은 시각이면 신청 ID 가 작은 순)으로 [limit] 건까지 읽는다.
     * 대상 조건은 [countUpcomingAppointments] 와 같다. 다른 목록과 달리 오름차순이라 커서 다음은 더 늦은 약속이다.
     *
     * @param cursor null 이면 처음부터, 아니면 이 위치 다음(더 늦게 시작하는 약속)부터
     */
    fun findUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey>

    /** 응답을 기다리는 신청(저장 상태가 대기이고 응답 기한이 [now] 보다 뒤)의 방향별 건수. */
    fun countPendingRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatPendingRequestCounts

    /**
     * 응답을 기다리는 신청을 신청 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)으로 [limit] 건까지 읽는다.
     * 대상 조건은 [countPendingRequests] 와 같다.
     *
     * @param direction null 이면 받은 신청과 보낸 신청 모두, 아니면 그 방향만
     * @param cursor null 이면 처음부터, 아니면 이 위치 다음(더 오래된 신청)부터
     */
    fun findPendingRequests(
        memberId: MemberId,
        direction: CoffeeChatRequestDirection?,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey>

    /**
     * 지금 [memberId] 가 응답할 신청의 건수와 그중 신청 ID 가 가장 작은 것. 커피챗 홈이 쓴다.
     * 대상은 [countPendingRequests] 와 같은 응답을 기다리는 신청 중 **지금 회차의 응답자가 [memberId] 인** 것이다.
     * 처음 신청한 방향이 아니라 회차의 응답자로 고른다
     * ([core.domain.coffeeChat.request.aggregate.CoffeeChatRequest.isCurrentResponder] 와 같은 기준).
     */
    fun findRespondableRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatRespondableRequests

    /**
     * 확정된 약속 중 시작 시각이 [startUntil] 과 같거나 앞선 것(지난 약속)의 건수.
     * [startUntil] 은 [core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule.pastUntil] 의 값이다.
     *
     * @param month null 이 아니면 [CoffeeChatPastAppointmentCounts.inPeriod] 는 그 달의 지난 약속만 센다
     */
    fun countPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
    ): CoffeeChatPastAppointmentCounts

    /**
     * 지난 약속을 시작 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)으로 [limit] 건까지 읽는다.
     * 대상 조건은 [countPastAppointments] 의 기간 안 건수와 같다.
     *
     * @param month null 이면 전체, 아니면 그 달에 시작한 약속만
     * @param cursor null 이면 처음부터, 아니면 이 위치 다음(더 오래된 약속)부터
     */
    fun findPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey>

    /**
     * 성사되지 않은 신청의 건수. 대상은 [core.domain.coffeeChat.request.service.CoffeeChatUnmatchedRequestRule] 과 같다:
     * 거절, 철회, 만료, 그리고 응답 기한이 [now] 와 같거나 앞선 대기 신청.
     */
    fun countUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
    ): Long

    /**
     * 성사되지 않은 신청을 끝난 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)으로 [limit] 건까지 읽는다.
     * 끝난 시각은 거절·철회는 그 상태가 된 시각, 만료는 응답 기한이다. 대상 조건은 [countUnmatchedRequests] 와 같다.
     *
     * @param cursor null 이면 처음부터, 아니면 이 위치 다음(더 먼저 끝난 신청)부터
     */
    fun findUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey>

    /**
     * [memberIds] 의 표시 정보를 한 번의 조회로 읽는다. 회원의 상태(탈퇴, 삭제 표시, 활동 정지)와 기수 소속으로 거르지 않는다.
     * 회원 행이 없는 ID 는 결과에서 빠진다.
     */
    fun findCounterparts(memberIds: Collection<MemberId>): Map<MemberId, CoffeeChatCounterpart>

    /**
     * [findCounterparts] 와 같은 표시 정보에 [cohortId] 기수의 팀 번호를 더해 한 번의 조회로 읽는다.
     * 회원의 상태와 기수 소속으로 거르지 않는 것도 같다. 팀 번호는 상대가 그 기수의 활동 회원이고 배정된 팀이 있을 때만 주고,
     * 그 밖에는 팀 번호만 null 이다.
     */
    fun findCounterpartsWithTeam(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Map<MemberId, CoffeeChatTeamCounterpart>
}
