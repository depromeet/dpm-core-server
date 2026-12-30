package core.persistence.coffeeChat.request.repository

import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMeetingReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderRecord
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUESTS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUEST_REMINDERS
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 만료 전환과 안내·리마인드의 대상 조회, 처리 기록 저장소. 시각은 신청 저장소와 같이 UTC 기준 DATETIME(6) 이다.
 *
 * 후보 조회는 상태가 앞에 오는 인덱스 두 개를 쓴다.
 * - (status, response_due_at): 대기 신청 가운데 기한이 지난 것(만료)과 기한이 남은 것(무응답 안내, 응답 리마인드)
 * - (status, confirmed_start_at): 확정 신청 가운데 약속이 다가온 것(만남 리마인드)
 * 이미 처리한 신청은 처리 기록의 유니크 키 (신청, 회차, 종류)로 뺀다.
 *
 * 조회에는 트랜잭션 선언을 붙이지 않는다. 주기 작업은 트랜잭션 밖에서 후보를 읽고, 건별 트랜잭션은 회원 행을 잠근 뒤의
 * 최신 값을 읽어야 하기 때문이다. 쓰기는 트랜잭션 없이는 실행되지 않는다.
 */
@Repository
class CoffeeChatRequestReminderRepository(
    private val dsl: DSLContext,
) : CoffeeChatRequestReminderPersistencePort {
    override fun findExpiryCandidates(
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate> =
        dsl
            .select(PARTY_FIELDS)
            .from(COFFEE_CHAT_REQUESTS)
            .where(COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name))
            .and(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.le(now.toUtc()))
            .and(after(afterId))
            .orderBy(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .limit(limit)
            .fetch(::toCandidate)

    override fun findPendingCandidates(
        kind: CoffeeChatReminderKind,
        requestedUntil: Instant,
        nudgedAfter: Instant?,
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate> {
        val recentlyNudged =
            nudgedAfter?.let {
                DSL.notExists(
                    DSL
                        .selectOne()
                        .from(COFFEE_CHAT_REQUEST_REMINDERS)
                        .where(recordedInCurrentRound(CoffeeChatReminderKind.NUDGE))
                        .and(COFFEE_CHAT_REQUEST_REMINDERS.PROCESSED_AT.gt(it.toUtc())),
                )
            } ?: DSL.noCondition()
        return dsl
            .select(PARTY_FIELDS)
            .from(COFFEE_CHAT_REQUESTS)
            .where(COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name))
            .and(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.gt(now.toUtc()))
            .and(COFFEE_CHAT_REQUESTS.REQUESTED_AT.le(requestedUntil.toUtc()))
            .and(
                DSL.notExists(
                    DSL.selectOne().from(COFFEE_CHAT_REQUEST_REMINDERS).where(recordedInCurrentRound(kind)),
                ),
            )
            .and(recentlyNudged)
            .and(after(afterId))
            .orderBy(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .limit(limit)
            .fetch(::toCandidate)
    }

    override fun findMeetingCandidates(
        startAfter: Instant,
        startUntil: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatMeetingReminderCandidate> =
        dsl
            .select(
                PARTY_FIELDS +
                    listOf(
                        COFFEE_CHAT_REQUESTS.CURRENT_ROUND_NO,
                        COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT,
                        COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT,
                    ),
            )
            .from(COFFEE_CHAT_REQUESTS)
            .where(COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.CONFIRMED.name))
            .and(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT.gt(startAfter.toUtc()))
            .and(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT.le(startUntil.toUtc()))
            .and(after(afterId))
            .orderBy(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .limit(limit)
            .fetch { record ->
                CoffeeChatMeetingReminderCandidate(
                    party = toCandidate(record),
                    roundNo = requireNotNull(record[COFFEE_CHAT_REQUESTS.CURRENT_ROUND_NO]),
                    confirmedStartAt = requireNotNull(record[COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT]).toInstant(),
                    confirmedAt = requireNotNull(record[COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT]).toInstant(),
                )
            }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun expire(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean =
        dsl
            .update(COFFEE_CHAT_REQUESTS)
            .set(COFFEE_CHAT_REQUESTS.STATUS, CoffeeChatRequestStatus.EXPIRED.name)
            .set(COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT, COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT)
            .set(COFFEE_CHAT_REQUESTS.UPDATED_AT, now.toUtc())
            .where(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.eq(id.value))
            .and(COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name))
            .and(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.le(now.toUtc()))
            .execute() == 1

    /**
     * 먼저 있는지 보고 없을 때만 넣는다. 호출자가 두 회원 행을 잠그고 있어 같은 신청의 기록을 동시에 넣는 트랜잭션은 없다.
     * 그 약속이 깨져 동시에 넣더라도 유니크 키가 한 건만 남기고, 진 쪽은 중복 키 오류로 롤백된다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordIfAbsent(
        id: CoffeeChatRequestId,
        roundNo: Int,
        kind: CoffeeChatReminderKind,
        now: Instant,
    ): Boolean {
        val exists =
            dsl.fetchExists(
                COFFEE_CHAT_REQUEST_REMINDERS,
                COFFEE_CHAT_REQUEST_REMINDERS.COFFEE_CHAT_REQUEST_ID.eq(id.value)
                    .and(COFFEE_CHAT_REQUEST_REMINDERS.ROUND_NO.eq(roundNo))
                    .and(COFFEE_CHAT_REQUEST_REMINDERS.KIND.eq(kind.name)),
            )
        if (exists) return false
        dsl
            .insertInto(COFFEE_CHAT_REQUEST_REMINDERS)
            .set(COFFEE_CHAT_REQUEST_REMINDERS.COFFEE_CHAT_REQUEST_ID, id.value)
            .set(COFFEE_CHAT_REQUEST_REMINDERS.ROUND_NO, roundNo)
            .set(COFFEE_CHAT_REQUEST_REMINDERS.KIND, kind.name)
            .set(COFFEE_CHAT_REQUEST_REMINDERS.PROCESSED_AT, now.toUtc())
            .execute()
        return true
    }

    override fun findRecords(requestIds: Collection<CoffeeChatRequestId>): List<CoffeeChatReminderRecord> {
        if (requestIds.isEmpty()) return emptyList()
        return dsl
            .selectFrom(COFFEE_CHAT_REQUEST_REMINDERS)
            .where(COFFEE_CHAT_REQUEST_REMINDERS.COFFEE_CHAT_REQUEST_ID.`in`(requestIds.map { it.value }.distinct()))
            .fetch { record ->
                CoffeeChatReminderRecord(
                    requestId = CoffeeChatRequestId(requireNotNull(record.coffeeChatRequestId)),
                    roundNo = requireNotNull(record.roundNo),
                    kind = CoffeeChatReminderKind.valueOf(requireNotNull(record.kind)),
                    processedAt = requireNotNull(record.processedAt).toInstant(),
                )
            }
    }

    /** 신청의 지금 회차에 [kind] 기록이 있다는 조건. 바깥 조회의 신청 행과 이어진다. */
    private fun recordedInCurrentRound(kind: CoffeeChatReminderKind): Condition =
        COFFEE_CHAT_REQUEST_REMINDERS.COFFEE_CHAT_REQUEST_ID.eq(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
            .and(COFFEE_CHAT_REQUEST_REMINDERS.ROUND_NO.eq(COFFEE_CHAT_REQUESTS.CURRENT_ROUND_NO))
            .and(COFFEE_CHAT_REQUEST_REMINDERS.KIND.eq(kind.name))

    private fun after(afterId: CoffeeChatRequestId?): Condition =
        afterId?.let { COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.gt(it.value) } ?: DSL.noCondition()

    private fun toCandidate(record: Record): CoffeeChatReminderCandidate =
        CoffeeChatReminderCandidate(
            requestId = CoffeeChatRequestId(requireNotNull(record[COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID])),
            requesterId = MemberId(requireNotNull(record[COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID])),
            receiverId = MemberId(requireNotNull(record[COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID])),
        )

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다. 조회 조건의 시각도 컬럼과 같은 정밀도로 비교하기 위해서다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    private fun LocalDateTime.toInstant(): Instant = toInstant(ZoneOffset.UTC)

    companion object {
        private val PARTY_FIELDS =
            listOf(
                COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID,
                COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID,
                COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID,
            )
    }
}
