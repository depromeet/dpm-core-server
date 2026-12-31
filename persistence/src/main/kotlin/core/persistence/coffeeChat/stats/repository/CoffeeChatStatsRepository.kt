package core.persistence.coffeeChat.stats.repository

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.stats.port.outbound.CoffeeChatStatsPersistencePort
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedRequestTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import core.domain.member.vo.MemberId
import core.persistence.member.repository.notTestAccountEmail
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.SelectJoinStep
import org.jooq.SelectOnConditionStep
import org.jooq.SelectSelectStep
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUESTS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEWS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REVIEW_KEYWORDS
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 명함에 붙이는 커피챗 지표의 집계 조회(jOOQ). 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 비교한다.
 *
 * 세는 일만 한다. 무엇을 응답으로 볼지, 어떤 후기를 집계에 넣을지는 도메인 규칙이 정하고
 * ([core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule],
 * [core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule]), 이 저장소는 규칙이 준 조건을 그대로 건다.
 * 여기서 정하는 것은 방향뿐이다. 응답 통계는 그 회원이 받은 신청만, 후기 집계는 그 회원의 상대가 쓴 후기만 센다.
 * 상대가 QA(`@dpm.test`) 계정인 신청과 후기는 세 조회 모두에서 같은 기준으로 뺀다.
 *
 * 트랜잭션 선언을 붙이지 않는다. 호출자의 읽기 전용 트랜잭션에 참여해 같은 스냅샷에서 읽는다.
 * 메서드마다 SQL 은 한 번이고 결과 행 수는 신청·후기의 양과 무관하다(상태 × 2, 한 행, 키워드 종류 수).
 */
@Repository
class CoffeeChatStatsRepository(
    private val dsl: DSLContext,
) : CoffeeChatStatsPersistencePort {
    /**
     * 받은 회원 컬럼으로 시작하는 인덱스로 그 회원이 받은 신청만 읽어 상태와 기한 경과 여부로 묶는다.
     * 기한 경과 여부는 `response_due_at <= now` 다. 응답·철회를 막는 조건(`response_due_at > now`)의 정확한 반대라서
     * 한 신청이 대기이면서 동시에 기한이 지난 것으로 세어지지 않는다.
     */
    override fun tallyReceivedRequests(
        receiverId: MemberId,
        now: Instant,
    ): List<CoffeeChatReceivedRequestTally> {
        val responseDuePassed =
            DSL.field(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT.le(now.toUtc())).`as`(RESPONSE_DUE_PASSED)
        val requestCount = DSL.count()
        val microsToStatusChange =
            DSL.sum(
                DSL.field(
                    "timestampdiff(microsecond, {0}, {1})",
                    SQLDataType.BIGINT,
                    COFFEE_CHAT_REQUESTS.REQUESTED_AT,
                    COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT,
                ),
            )
        return dsl
            .select(COFFEE_CHAT_REQUESTS.STATUS, responseDuePassed, requestCount, microsToStatusChange)
            .from(COFFEE_CHAT_REQUESTS)
            .leftJoinCounterpart(COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID)
            .where(COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID.eq(receiverId.value))
            .and(notTestAccountEmail())
            // 조건식에 바인드 값이 있어 SELECT 의 식과 같은 식으로 인식되지 않을 수 있으므로 별칭으로 묶는다.
            .groupBy(COFFEE_CHAT_REQUESTS.STATUS, DSL.field(DSL.name(RESPONSE_DUE_PASSED)))
            .fetch { record ->
                CoffeeChatReceivedRequestTally(
                    status = CoffeeChatRequestStatus.valueOf(requireNotNull(record[COFFEE_CHAT_REQUESTS.STATUS])),
                    responseDuePassed = requireNotNull(record[responseDuePassed]),
                    count = record[requestCount].toLong(),
                    timeToStatusChange = record[microsToStatusChange].toMicrosDuration(),
                )
            }
    }

    override fun tallyReceivedReviews(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): CoffeeChatReceivedReviewTally {
        val reviewCount = DSL.count()
        val writerCount = DSL.countDistinct(COFFEE_CHAT_REVIEWS.WRITER_MEMBER_ID)
        val commentCount = DSL.count(COFFEE_CHAT_REVIEWS.COMMENT_TEXT)
        val commentWriterCount =
            DSL.countDistinct(
                DSL.`when`(COFFEE_CHAT_REVIEWS.COMMENT_TEXT.isNotNull, COFFEE_CHAT_REVIEWS.WRITER_MEMBER_ID),
            )
        return dsl
            .select(reviewCount, writerCount, commentCount, commentWriterCount)
            .fromReceivedReviews(targetId, criteria)
            .where(notTestAccountEmail())
            .fetchOne { record ->
                CoffeeChatReceivedReviewTally(
                    reviewCount = record[reviewCount].toLong(),
                    writerCount = record[writerCount].toLong(),
                    commentCount = record[commentCount].toLong(),
                    commentWriterCount = record[commentWriterCount].toLong(),
                )
            } ?: CoffeeChatReceivedReviewTally.EMPTY
    }

    /** 한 후기에 같은 키워드는 한 번만 저장되므로(유니크 키) 행 수가 곧 그 키워드를 고른 후기 수다. */
    override fun countReceivedReviewKeywords(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): Map<CoffeeChatReviewKeyword, Long> {
        val selectedCount = DSL.count()
        return dsl
            .select(COFFEE_CHAT_REVIEW_KEYWORDS.KEYWORD, selectedCount)
            .fromReceivedReviews(targetId, criteria)
            .join(COFFEE_CHAT_REVIEW_KEYWORDS)
            .on(COFFEE_CHAT_REVIEW_KEYWORDS.COFFEE_CHAT_REVIEW_ID.eq(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REVIEW_ID))
            .where(notTestAccountEmail())
            .groupBy(COFFEE_CHAT_REVIEW_KEYWORDS.KEYWORD)
            .fetch()
            .associate { record ->
                CoffeeChatReviewKeyword.valueOf(requireNotNull(record[COFFEE_CHAT_REVIEW_KEYWORDS.KEYWORD])) to
                    record[selectedCount].toLong()
            }
    }

    /**
     * [targetId] 가 받은 후기: [targetId] 가 당사자인 확정 약속에서 **상대가** 쓴 후기 가운데 [criteria] 에 맞는 것.
     *
     * 신청자였던 약속과 받은 회원이었던 약속을 따로 찾아 합친다. 방향마다 (회원, 확정 시작 시각) 인덱스를 쓰기 위해서다.
     * 방향이 정해지면 상대가 누구인지도 정해지므로, 후기는 (신청, 작성자) 유니크 키로 한 건씩 찾는다.
     * 그래서 [targetId] 가 쓴 후기와 다른 회원끼리의 약속에 남은 후기는 읽지 않는다.
     * 신청자와 받은 회원은 서로 다르므로(CHECK) 한 약속이 두 갈래에 함께 나오지 않는다.
     *
     * 후기 작성자의 회원 행까지 붙여 돌려준다. 호출하는 쪽은 WHERE 에 [notTestAccountEmail] 을 걸어 QA 계정의 후기를 뺀다.
     */
    private fun SelectSelectStep<out Record>.fromReceivedReviews(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): SelectOnConditionStep<out Record> {
        val aggregated = aggregatedAppointment(criteria)
        val appointments =
            dsl
                .select(
                    COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.`as`(APPOINTMENT_REQUEST_ID),
                    COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID.`as`(APPOINTMENT_COUNTERPART_ID),
                )
                .from(COFFEE_CHAT_REQUESTS)
                .where(COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID.eq(targetId.value))
                .and(aggregated)
                .unionAll(
                    dsl
                        .select(
                            COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID.`as`(APPOINTMENT_REQUEST_ID),
                            COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID.`as`(APPOINTMENT_COUNTERPART_ID),
                        )
                        .from(COFFEE_CHAT_REQUESTS)
                        .where(COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID.eq(targetId.value))
                        .and(aggregated),
                )
                .asTable(APPOINTMENTS)
        val requestId: Field<Long?> = requireNotNull(appointments.field(APPOINTMENT_REQUEST_ID, SQLDataType.BIGINT))
        val counterpartId: Field<Long?> =
            requireNotNull(appointments.field(APPOINTMENT_COUNTERPART_ID, SQLDataType.BIGINT))
        return from(appointments)
            .join(COFFEE_CHAT_REVIEWS)
            .on(COFFEE_CHAT_REVIEWS.COFFEE_CHAT_REQUEST_ID.eq(requestId))
            .and(COFFEE_CHAT_REVIEWS.WRITER_MEMBER_ID.eq(counterpartId))
            .and(COFFEE_CHAT_REVIEWS.REVIEW_TYPE.`in`(criteria.types.map { it.name }))
            .leftJoinCounterpart(COFFEE_CHAT_REVIEWS.WRITER_MEMBER_ID)
    }

    /**
     * 상대 회원(받은 신청의 신청자, 받은 후기의 작성자)을 기본 키로 한 건 붙인다. 붙인 쪽은 WHERE 에
     * [notTestAccountEmail] 을 걸어 QA(`@dpm.test`) 계정의 신청·후기를 뺀다. 집계 대상 회원 본인에게는 걸지 않는다.
     *
     * LEFT JOIN 이라 회원 행은 거르는 데 쓰지 않는다. 탈퇴·삭제 표시된 회원이나 기수가 바뀐 회원의 것은 그대로 남고,
     * 회원 행을 찾지 못해도 가입 이메일이 NULL 로 읽혀 조건을 통과한다. 행 수도 늘지 않는다.
     *
     * 스스로 탈퇴한 회원은 가입 이메일이 익명 주소로 바뀐다. QA 계정도 탈퇴하면 QA 였는지 알 수 없어 그 뒤로는 집계에 들어간다.
     */
    private fun SelectJoinStep<out Record>.leftJoinCounterpart(
        counterpartId: Field<Long?>,
    ): SelectOnConditionStep<out Record> = leftJoin(MEMBERS).on(MEMBERS.MEMBER_ID.eq(counterpartId))

    /**
     * 집계에 넣는 약속: 일정이 확정됐고 시작 시각이 [criteria] 의 경계보다 앞이다.
     * 후기 작성·조회가 약속으로 보는 조건(확정 상태이고 확정 일시가 있다)과 같다.
     */
    private fun aggregatedAppointment(criteria: CoffeeChatReviewAggregationCriteria): Condition =
        COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.CONFIRMED.name)
            .and(COFFEE_CHAT_REQUESTS.CONFIRMED_START_AT.lt(criteria.confirmedStartBefore.toUtc()))

    private fun BigDecimal?.toMicrosDuration(): Duration = Duration.of(this?.longValueExact() ?: 0L, ChronoUnit.MICROS)

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다. 조회 조건의 시각도 컬럼과 같은 정밀도로 비교하기 위해서다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    private companion object {
        const val RESPONSE_DUE_PASSED = "response_due_passed"
        const val APPOINTMENTS = "received_appointments"
        const val APPOINTMENT_REQUEST_ID = "appointment_request_id"
        const val APPOINTMENT_COUNTERPART_ID = "appointment_counterpart_id"
    }
}
