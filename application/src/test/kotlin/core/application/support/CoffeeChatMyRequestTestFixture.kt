package core.application.support

import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatMyRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatPastAppointmentCounts
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatPendingRequestCounts
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatRespondableRequests
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatTeamCounterpart
import core.domain.coffeeChat.request.service.CoffeeChatUnmatchedRequestRule
import core.domain.coffeeChat.request.vo.CoffeeChatHistoryMonth
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 내 커피챗 목록 조회(예정된 약속, 신청함, 히스토리)를 Fake 포트 위에 조립한다.
 * 신청과 회원 행은 [CoffeeChatRequestTestFixture] 의 Fake 를 그대로 쓰므로, 신청 생성·수락·거절·철회 서비스로 만든 상태를
 * 같은 데이터에서 목록으로 읽을 수 있다. 목록 조회 서비스는 실제 구현이다. 신청함의 가능한 행동도 신청 상세·알림함과 같은
 * 판정([CoffeeChatRequestTestFixture.requestActionResolver])과 같은 처리 기록 Fake 를 쓴다.
 * 실제 SQL 의 필터·정렬·건수는 MySQL 통합 테스트(CoffeeChatMyRequestMySqlIntegrationTest)에서 검증한다.
 */
class CoffeeChatMyRequestTestFixture {
    val requests = CoffeeChatRequestTestFixture()
    val clock: MutableClock = requests.clock
    val lists = FakeCoffeeChatMyRequestPersistencePort(requests.requests, requests.members)
    val service =
        CoffeeChatMyRequestQueryService(
            coffeeChatMyRequestPersistencePort = lists,
            coffeeChatRequestPersistencePort = requests.requests,
            coffeeChatRequestActionResolver = requests.requestActionResolver,
            clock = clock,
        )
}

/**
 * 인메모리 내 커피챗 목록 조회. 신청 Fake 저장소의 행을 운영 쿼리와 같은 규칙으로 거르고 정렬한다
 * (당사자, 상태와 기한·시작 시각의 경계, 방향, KST 달, 정렬 값과 신청 ID 로 이어지는 커서).
 * [calls] 에 조회 인자를 남겨 서비스가 한 요청에서 같은 판정 시각을 쓰는지, 한 건 더 읽는지 볼 수 있게 한다.
 */
class FakeCoffeeChatMyRequestPersistencePort(
    private val requests: FakeCoffeeChatRequestPersistencePort,
    private val members: FakeMemberProfileLockPort,
    /** 회원이 그 기수에서 속한 팀의 번호. 배정된 팀이 없으면 null. 홈의 상대 표시에만 쓴다. */
    private val teamNumberOf: (MemberId, CohortId) -> Int? = { _, _ -> null },
) : CoffeeChatMyRequestPersistencePort {
    data class Call(
        val query: String,
        val memberId: MemberId,
        val at: Instant,
        val direction: CoffeeChatRequestDirection? = null,
        val month: CoffeeChatHistoryMonth? = null,
        val cursor: CoffeeChatMyRequestKey? = null,
        val limit: Int? = null,
    )

    val calls = mutableListOf<Call>()

    /** 상대 표시 정보를 읽은 호출의 회원 ID 목록. 페이지마다 한 번만 읽는지 볼 때 쓴다. */
    val counterpartQueries = mutableListOf<Set<Long>>()

    /** 팀 번호와 함께 상대 표시 정보를 읽은 호출의 (회원 ID 목록, 기수). */
    val teamCounterpartQueries = mutableListOf<Pair<Set<Long>, CohortId>>()

    /** 목록 조회 결과의 맨 앞에 끼워 넣을 위치. 저장소가 잘못된 신청을 돌려준 상황을 만들 때 쓴다. */
    var injectedKeys: List<CoffeeChatMyRequestKey> = emptyList()

    @Synchronized
    override fun countUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
    ): Long {
        calls += Call("upcomingCount", memberId, startAfter)
        return upcomingAppointments(memberId, startAfter).size.toLong()
    }

    @Synchronized
    override fun findUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        calls += Call("upcoming", memberId, startAfter, cursor = cursor, limit = limit)
        return oldestFirst(upcomingAppointments(memberId, startAfter), cursor, limit)
    }

    @Synchronized
    override fun countPendingRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatPendingRequestCounts {
        calls += Call("pendingCount", memberId, now)
        val pending = mine(memberId).filter { it.isPendingAt(now) }
        return CoffeeChatPendingRequestCounts(
            received = pending.count { it.receiverId == memberId }.toLong(),
            sent = pending.count { it.requesterId == memberId }.toLong(),
        )
    }

    @Synchronized
    override fun findPendingRequests(
        memberId: MemberId,
        direction: CoffeeChatRequestDirection?,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        calls += Call("pending", memberId, now, direction = direction, cursor = cursor, limit = limit)
        return newestFirst(
            mine(memberId)
                .filter { it.isPendingAt(now) }
                .filter { direction == null || it.directionFor(memberId) == direction }
                .map { CoffeeChatMyRequestKey(it.requestedAt, it.requireId()) },
            cursor,
            limit,
        )
    }

    @Synchronized
    override fun findRespondableRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatRespondableRequests {
        calls += Call("respondable", memberId, now)
        val respondable = mine(memberId).filter { it.isPendingAt(now) && it.isCurrentResponder(memberId) }
        return CoffeeChatRespondableRequests(
            count = respondable.size.toLong(),
            firstRequestId = respondable.minByOrNull { it.requireId().value }?.requireId(),
        )
    }

    @Synchronized
    override fun countPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
    ): CoffeeChatPastAppointmentCounts {
        calls += Call("pastCount", memberId, startUntil, month = month)
        val past = pastAppointments(memberId, startUntil)
        return CoffeeChatPastAppointmentCounts(
            met = past.size.toLong(),
            inPeriod = past.count { month == null || month.contains(it.sortAt) }.toLong(),
        )
    }

    @Synchronized
    override fun findPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        calls += Call("past", memberId, startUntil, month = month, cursor = cursor, limit = limit)
        return newestFirst(
            pastAppointments(memberId, startUntil).filter { month == null || month.contains(it.sortAt) },
            cursor,
            limit,
        )
    }

    @Synchronized
    override fun countUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
    ): Long {
        calls += Call("unmatchedCount", memberId, now)
        return unmatched(memberId, now).size.toLong()
    }

    @Synchronized
    override fun findUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        calls += Call("unmatched", memberId, now, cursor = cursor, limit = limit)
        return newestFirst(unmatched(memberId, now), cursor, limit)
    }

    @Synchronized
    override fun findCounterparts(memberIds: Collection<MemberId>): Map<MemberId, CoffeeChatCounterpart> {
        counterpartQueries += memberIds.map { it.value }.toSet()
        // 회원 행이 있으면 상태와 무관하게 읽는다(탈퇴·삭제 표시 포함).
        return memberIds
            .mapNotNull { members.profiles[it.value] }
            .associate { MemberId(it.memberId) to CoffeeChatCounterpart(MemberId(it.memberId), it.name, it.part) }
    }

    @Synchronized
    override fun findCounterpartsWithTeam(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Map<MemberId, CoffeeChatTeamCounterpart> {
        teamCounterpartQueries += memberIds.map { it.value }.toSet() to cohortId
        return memberIds
            .mapNotNull { members.profiles[it.value] }
            .associate {
                val memberId = MemberId(it.memberId)
                memberId to
                    CoffeeChatTeamCounterpart(
                        counterpart = CoffeeChatCounterpart(memberId, it.name, it.part),
                        teamNumber = teamNumberOf(memberId, cohortId),
                    )
            }
    }

    private fun mine(memberId: MemberId): List<CoffeeChatRequest> = requests.all().filter { it.isParty(memberId) }

    private fun CoffeeChatRequest.isPendingAt(now: Instant): Boolean =
        status == CoffeeChatRequestStatus.PENDING && responseDueAt.isAfter(now)

    private fun upcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
    ): List<CoffeeChatMyRequestKey> =
        mine(memberId)
            .filter { it.status == CoffeeChatRequestStatus.CONFIRMED }
            .filter { requireNotNull(it.confirmedStartAt).isAfter(startAfter) }
            .map { CoffeeChatMyRequestKey(requireNotNull(it.confirmedStartAt), it.requireId()) }

    private fun pastAppointments(
        memberId: MemberId,
        startUntil: Instant,
    ): List<CoffeeChatMyRequestKey> =
        mine(memberId)
            .filter { it.status == CoffeeChatRequestStatus.CONFIRMED }
            .filter { !requireNotNull(it.confirmedStartAt).isAfter(startUntil) }
            .map { CoffeeChatMyRequestKey(requireNotNull(it.confirmedStartAt), it.requireId()) }

    private fun unmatched(
        memberId: MemberId,
        now: Instant,
    ): List<CoffeeChatMyRequestKey> =
        mine(memberId).mapNotNull { request ->
            CoffeeChatUnmatchedRequestRule.closedAt(
                request,
                now,
            )?.let { CoffeeChatMyRequestKey(it, request.requireId()) }
        }

    private fun CoffeeChatHistoryMonth.contains(startAt: Instant): Boolean =
        !startAt.isBefore(startInclusive) && startAt.isBefore(endExclusive)

    private fun newestFirst(
        keys: List<CoffeeChatMyRequestKey>,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        val newestFirst = compareByDescending<CoffeeChatMyRequestKey> { it.sortAt }.thenByDescending { it.id.value }
        val afterCursor =
            keys.sortedWith(newestFirst).filter { key ->
                cursor == null ||
                    key.sortAt.isBefore(cursor.sortAt) ||
                    (key.sortAt == cursor.sortAt && key.id.value < cursor.id.value)
            }
        return (injectedKeys + afterCursor).take(limit)
    }

    /** 예정된 약속의 순서: 정렬 값이 작은 순, 같으면 신청 ID 가 작은 순. 커서 다음은 그보다 뒤(더 늦은 약속)다. */
    private fun oldestFirst(
        keys: List<CoffeeChatMyRequestKey>,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        val oldestFirst = compareBy<CoffeeChatMyRequestKey> { it.sortAt }.thenBy { it.id.value }
        val afterCursor =
            keys.sortedWith(oldestFirst).filter { key ->
                cursor == null ||
                    key.sortAt.isAfter(cursor.sortAt) ||
                    (key.sortAt == cursor.sortAt && key.id.value > cursor.id.value)
            }
        return (injectedKeys + afterCursor).take(limit)
    }
}
