package core.persistence.coffeeChat.request.repository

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
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.persistence.member.repository.currentCohortActiveMemberCondition
import core.persistence.member.repository.currentCohortTeamNumberField
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Record2
import org.jooq.Select
import org.jooq.SortField
import org.jooq.Table
import org.jooq.TableField
import org.jooq.dsl.tables.records.CoffeeChatRequestsRecord
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUESTS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUEST_ROUNDS
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 내 커피챗 목록(예정된 약속, 신청함, 히스토리) 조회(jOOQ). 읽기만 하며 호출자의 읽기 전용 트랜잭션에 참여한다.
 * 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 비교한다.
 *
 * 당사자 조건은 "내가 신청자인 신청"과 "내가 받은 회원인 신청"을 따로 읽어 합친다(UNION ALL). 두 컬럼을 OR 로 묶으면
 * 회원이 앞에 오는 인덱스를 쓰지 못하기 때문이다. 한 신청의 신청자와 받은 회원은 서로 다르므로(CHECK) 한 건이 두 번 읽히지 않는다.
 * 방향 필터가 있으면 한쪽만 읽는다. 목록과 건수는 같은 합친 결과([mine])에서 나온다.
 *
 * 쓰는 인덱스(모두 이미 있다. 새 인덱스는 더하지 않았다)
 * - 신청자 쪽: idx_coffee_chat_requests_requester_status_receiver (requester_member_id, status, …),
 *   idx_coffee_chat_requests_requester_confirmed_start (requester_member_id, confirmed_start_at)
 * - 받은 회원 쪽: idx_coffee_chat_requests_receiver_cohort_status (receiver_member_id, cohort_id, status),
 *   idx_coffee_chat_requests_receiver_confirmed_start (receiver_member_id, confirmed_start_at)
 * 어느 조회든 회원 한 명의 신청 행 안에서만 거르고 정렬한다. 신청함과 성사되지 않은 신청의 정렬 값(신청 시각, 끝난 시각)은
 * 인덱스 순서가 아니어서 그 회원의 대상 행을 정렬하지만, 한 회원이 주고받은 신청 수만큼이라 정렬용 인덱스를 따로 두지 않는다.
 *
 * 목록 조회는 페이지에 들어갈 신청의 ID 와 정렬 값만 고른다. 이야기·오픈채팅 링크·거절 사유는 어떤 조회도 고르지 않는다.
 */
@Repository
class CoffeeChatMyRequestRepository(
    private val dsl: DSLContext,
) : CoffeeChatMyRequestPersistencePort {
    override fun countUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
    ): Long {
        val mine = mine(memberId, null, upcomingAppointment(startAfter), COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT)
        return dsl.selectCount().from(mine).fetchOne(0, Long::class.java) ?: 0L
    }

    override fun findUpcomingAppointments(
        memberId: MemberId,
        startAfter: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> =
        findPage(
            mine = mine(memberId, null, upcomingAppointment(startAfter), COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT),
            cursor = cursor,
            limit = limit,
            newestFirst = false,
        )

    override fun countPendingRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatPendingRequestCounts {
        val pending = pendingAt(now)
        val received = countField(memberId, CoffeeChatRequestDirection.RECEIVED, pending)
        val sent = countField(memberId, CoffeeChatRequestDirection.SENT, pending)
        val row = requireNotNull(dsl.select(received, sent).fetchOne())
        return CoffeeChatPendingRequestCounts(
            received = row.value1()?.toLong() ?: 0L,
            sent = row.value2()?.toLong() ?: 0L,
        )
    }

    override fun findPendingRequests(
        memberId: MemberId,
        direction: CoffeeChatRequestDirection?,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> =
        findPage(
            mine = mine(memberId, direction, pendingAt(now), COFFEE_CHAT_REQUESTS.REQUESTED_AT),
            cursor = cursor,
            limit = limit,
            newestFirst = true,
        )

    /**
     * 응답을 기다리는 내 신청([pendingAt]) 중 지금 회차의 응답자가 나인 것을 센다. 신청함과 같은 대기 조건을 쓰므로
     * 응답 기한의 경계가 신청함과 어긋나지 않는다. 회차는 (신청 ID, 회차 번호) 유니크 키로 신청마다 한 행만 읽는다.
     */
    override fun findRespondableRequests(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatRespondableRequests {
        val round = COFFEE_CHAT_REQUEST_ROUNDS
        val awaitingMyResponse =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(round)
                    .where(round.COFFEE_CHAT_REQUEST_ID.eq(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID))
                    .and(round.ROUND_NO.eq(COFFEE_CHAT_REQUESTS.CURRENT_ROUND_NO))
                    .and(round.RESPONDER_MEMBER_ID.eq(memberId.value)),
            )
        val mine = mine(memberId, null, pendingAt(now).and(awaitingMyResponse), COFFEE_CHAT_REQUESTS.REQUESTED_AT)
        val row = requireNotNull(dsl.select(DSL.count(), DSL.min(mine.requestId())).from(mine).fetchOne())
        return CoffeeChatRespondableRequests(
            count = row.value1()?.toLong() ?: 0L,
            firstRequestId = row.value2()?.let(::CoffeeChatRequestId),
        )
    }

    override fun countPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
    ): CoffeeChatPastAppointmentCounts {
        val mine = mine(memberId, null, pastAppointment(startUntil), COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT)
        val met = DSL.count()
        val inPeriod = if (month == null) met else DSL.count().filterWhere(inMonth(mine.sortAt(), month))
        val row = requireNotNull(dsl.select(met.`as`("met"), inPeriod.`as`("in_period")).from(mine).fetchOne())
        return CoffeeChatPastAppointmentCounts(
            met = row.value1()?.toLong() ?: 0L,
            inPeriod = row.value2()?.toLong() ?: 0L,
        )
    }

    override fun findPastAppointments(
        memberId: MemberId,
        startUntil: Instant,
        month: CoffeeChatHistoryMonth?,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> {
        val startedInPeriod =
            if (month == null) {
                pastAppointment(startUntil)
            } else {
                pastAppointment(startUntil).and(inMonth(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT, month))
            }
        return findPage(
            mine = mine(memberId, null, startedInPeriod, COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT),
            cursor = cursor,
            limit = limit,
            newestFirst = true,
        )
    }

    override fun countUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
    ): Long {
        val mine = mine(memberId, null, unmatchedAt(now), closedAt())
        return dsl.selectCount().from(mine).fetchOne(0, Long::class.java) ?: 0L
    }

    override fun findUnmatchedRequests(
        memberId: MemberId,
        now: Instant,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
    ): List<CoffeeChatMyRequestKey> =
        findPage(
            mine = mine(memberId, null, unmatchedAt(now), closedAt()),
            cursor = cursor,
            limit = limit,
            newestFirst = true,
        )

    override fun findCounterparts(memberIds: Collection<MemberId>): Map<MemberId, CoffeeChatCounterpart> {
        if (memberIds.isEmpty()) return emptyMap()
        return dsl
            .select(MEMBERS.MEMBER_ID, MEMBERS.NAME, MEMBERS.PART)
            .from(MEMBERS)
            .where(MEMBERS.MEMBER_ID.`in`(memberIds.map { it.value }.distinct()))
            .fetch(::toCounterpart)
            .associateBy { it.memberId }
    }

    /**
     * 팀 번호는 디퍼 목록과 같은 식([currentCohortTeamNumberField])으로 회원마다 한 값을 읽는다. 조회는 한 번이다.
     * 팀 번호는 명함과 같이 그 기수의 활동 회원([currentCohortActiveMemberCondition])일 때만 준다.
     * 탈퇴했거나 활동이 끝난 상대는 팀 배정 행이 남아 있어도 null 이다. 이름·파트는 상태와 무관하게 준다.
     */
    override fun findCounterpartsWithTeam(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Map<MemberId, CoffeeChatTeamCounterpart> {
        if (memberIds.isEmpty()) return emptyMap()
        val teamNumber =
            DSL
                .`when`(
                    currentCohortActiveMemberCondition(cohortId.value),
                    currentCohortTeamNumberField(cohortId.value),
                ).`as`("counterpart_team_number")
        return dsl
            .select(MEMBERS.MEMBER_ID, MEMBERS.NAME, MEMBERS.PART, teamNumber)
            .from(MEMBERS)
            .where(MEMBERS.MEMBER_ID.`in`(memberIds.map { it.value }.distinct()))
            .fetch { record -> CoffeeChatTeamCounterpart(toCounterpart(record), record[teamNumber]) }
            .associateBy { it.counterpart.memberId }
    }

    private fun toCounterpart(record: Record): CoffeeChatCounterpart =
        CoffeeChatCounterpart(
            memberId = MemberId(requireNotNull(record[MEMBERS.MEMBER_ID])),
            name = requireNotNull(record[MEMBERS.NAME]),
            // 신청 상세의 상대 표시와 같은 기준이다. 알 수 없는 파트 값은 미배정으로 내려준다.
            part = record[MEMBERS.PART]?.let { runCatching { MemberPart.valueOf(it) }.getOrNull() },
        )

    /**
     * [limit] 건을 한 방향으로 읽는다. [newestFirst] 면 정렬 값이 큰 순(같으면 신청 ID 가 큰 순), 아니면 작은 순(같으면 신청 ID 가
     * 작은 순)이다. [cursor] 가 있으면 그 방향으로 그 위치보다 뒤에 놓이는 항목부터다.
     * 정렬 값과 신청 ID 를 함께 비교하므로 같은 시각의 신청이 페이지 경계에 걸려도 빠지거나 두 번 나오지 않는다.
     */
    private fun findPage(
        mine: Table<Record2<Long?, LocalDateTime?>>,
        cursor: CoffeeChatMyRequestKey?,
        limit: Int,
        newestFirst: Boolean,
    ): List<CoffeeChatMyRequestKey> {
        val sortAt = mine.sortAt()
        val requestId = mine.requestId()
        val after: Condition =
            if (cursor == null) {
                DSL.noCondition()
            } else {
                val cursorAt = cursor.sortAt.toUtc()
                val cursorId = cursor.id.value
                if (newestFirst) {
                    sortAt.lt(cursorAt).or(sortAt.eq(cursorAt).and(requestId.lt(cursorId)))
                } else {
                    sortAt.gt(cursorAt).or(sortAt.eq(cursorAt).and(requestId.gt(cursorId)))
                }
            }
        val order: List<SortField<*>> =
            if (newestFirst) listOf(sortAt.desc(), requestId.desc()) else listOf(sortAt.asc(), requestId.asc())
        return dsl
            .select(requestId, sortAt)
            .from(mine)
            .where(after)
            .orderBy(order)
            .limit(limit)
            .fetch(::toKey)
    }

    /**
     * [memberId] 가 당사자인 신청 중 [condition] 에 맞는 것의 (신청 ID, 정렬 값).
     * [direction] 이 null 이면 보낸 신청과 받은 신청을 합치고, 아니면 그 방향만 읽는다.
     */
    private fun mine(
        memberId: MemberId,
        direction: CoffeeChatRequestDirection?,
        condition: Condition,
        sortAt: Field<LocalDateTime?>,
    ): Table<Record2<Long?, LocalDateTime?>> {
        val rows: Select<Record2<Long?, LocalDateTime?>> =
            when (direction) {
                null ->
                    keysOf(CoffeeChatRequestDirection.SENT, memberId, condition, sortAt)
                        .unionAll(keysOf(CoffeeChatRequestDirection.RECEIVED, memberId, condition, sortAt))
                else -> keysOf(direction, memberId, condition, sortAt)
            }
        return rows.asTable(MINE)
    }

    private fun keysOf(
        direction: CoffeeChatRequestDirection,
        memberId: MemberId,
        condition: Condition,
        sortAt: Field<LocalDateTime?>,
    ) = dsl
        .select(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.`as`(REQUEST_ID), sortAt.`as`(SORT_AT))
        .from(COFFEE_CHAT_REQUESTS)
        .where(partyColumn(direction).eq(memberId.value))
        .and(condition)

    /** [direction] 방향의 신청 중 [condition] 에 맞는 것의 수를 한 값으로 고르는 식. */
    private fun countField(
        memberId: MemberId,
        direction: CoffeeChatRequestDirection,
        condition: Condition,
    ): Field<Int> =
        DSL.field(
            dsl
                .selectCount()
                .from(COFFEE_CHAT_REQUESTS)
                .where(partyColumn(direction).eq(memberId.value))
                .and(condition),
        ).`as`(direction.name.lowercase())

    /** 신청을 [direction] 방향으로 보는 회원의 컬럼. 보낸 신청이면 신청자, 받은 신청이면 받은 회원이다. */
    private fun partyColumn(direction: CoffeeChatRequestDirection): TableField<CoffeeChatRequestsRecord, Long?> =
        when (direction) {
            CoffeeChatRequestDirection.SENT -> COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID
            CoffeeChatRequestDirection.RECEIVED -> COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID
        }

    private fun confirmed(): Condition = COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.CONFIRMED.name)

    /** 예정된 약속: 확정됐고 시작 시각이 [startAfter] 보다 뒤다. [pastAppointment] 와는 시작 시각에서 정확히 갈린다. */
    private fun upcomingAppointment(startAfter: Instant): Condition =
        confirmed().and(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT.gt(startAfter.toUtc()))

    /** 지난 약속: 확정됐고 시작 시각이 [startUntil] 과 같거나 앞선다. */
    private fun pastAppointment(startUntil: Instant): Condition =
        confirmed().and(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT.le(startUntil.toUtc()))

    /** [startAt] 이 [month] 안(1일 00:00 KST 이상, 다음 달 1일 00:00 KST 미만)인지. */
    private fun inMonth(
        startAt: Field<LocalDateTime?>,
        month: CoffeeChatHistoryMonth,
    ): Condition = startAt.ge(month.startInclusive.toUtc()).and(startAt.lt(month.endExclusive.toUtc()))

    /**
     * 응답을 기다리는 신청: 저장된 상태가 PENDING 이고 응답 기한이 [now] 보다 뒤다.
     * [core.domain.coffeeChat.request.aggregate.CoffeeChatRequest.statusAt] 이 PENDING 인 것과 같은 기준이다.
     */
    private fun pendingAt(now: Instant): Condition =
        COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name)
            .and(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.gt(now.toUtc()))

    /**
     * 성사되지 않은 신청: 거절·철회·만료로 저장된 신청과, 저장 상태는 PENDING 이지만 응답 기한이 [now] 와 같거나 앞선 신청.
     * [CoffeeChatUnmatchedRequestRule] 과 같은 기준이다. [pendingAt] 과는 응답 기한에서 정확히 갈린다.
     */
    private fun unmatchedAt(now: Instant): Condition =
        closedAtStatusChange()
            .or(COFFEE_CHAT_REQUESTS.STATUS.`in`(CoffeeChatUnmatchedRequestRule.CLOSED_AT_RESPONSE_DUE.map { it.name }))
            .or(
                COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name)
                    .and(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.le(now.toUtc())),
            )

    /**
     * 성사되지 않은 신청이 끝난 시각. 거절·철회는 그 상태가 된 시각, 그 밖(만료, 기한이 지난 대기)은 응답 기한이다.
     * [CoffeeChatUnmatchedRequestRule.closedAt] 과 같은 값이다. [unmatchedAt] 에 맞는 행에만 쓴다.
     */
    private fun closedAt(): Field<LocalDateTime?> =
        DSL.`when`(closedAtStatusChange(), COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT)
            .otherwise(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT)

    private fun closedAtStatusChange(): Condition =
        COFFEE_CHAT_REQUESTS.STATUS.`in`(CoffeeChatUnmatchedRequestRule.CLOSED_AT_STATUS_CHANGE.map { it.name })

    private fun Table<Record2<Long?, LocalDateTime?>>.requestId(): Field<Long?> =
        requireNotNull(field(REQUEST_ID, Long::class.javaObjectType))

    private fun Table<Record2<Long?, LocalDateTime?>>.sortAt(): Field<LocalDateTime?> =
        requireNotNull(field(SORT_AT, LocalDateTime::class.java))

    private fun toKey(record: Record2<Long?, LocalDateTime?>): CoffeeChatMyRequestKey =
        CoffeeChatMyRequestKey(
            sortAt = requireNotNull(record.value2()).toInstant(ZoneOffset.UTC),
            id = CoffeeChatRequestId(requireNotNull(record.value1())),
        )

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다. 컬럼 값이 마이크로초 단위라, 버린 값과 비교해도 버리기 전과 결과가 같다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    companion object {
        private const val MINE = "mine"
        private const val REQUEST_ID = "request_id"
        private const val SORT_AT = "sort_at"
    }
}
