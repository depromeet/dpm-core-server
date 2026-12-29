package core.persistence.coffeeChat.request.repository

import core.domain.coffeeChat.request.aggregate.CoffeeChatProposalRound
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUESTS
import org.jooq.dsl.tables.references.COFFEE_CHAT_REQUEST_ROUNDS
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * 커피챗 신청 저장소. 읽기와 쓰기를 모두 jOOQ 로 하고, 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 읽고 쓴다.
 *
 * 조회에는 트랜잭션 선언을 붙이지 않는다. 호출자의 트랜잭션(회원 행을 잠근 READ_COMMITTED 트랜잭션)에 그대로 참여해
 * 잠금 뒤에 커밋된 최신 신청을 읽어야 하기 때문이다.
 */
@Repository
class CoffeeChatRequestRepository(
    private val dsl: DSLContext,
) : CoffeeChatRequestPersistencePort {
    // 신청 저장은 두 회원 행 잠금과 같은 트랜잭션이어야 한다. 서비스를 거치지 않고 불러도 트랜잭션 없이는 실행되지 않게 한다.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun save(request: CoffeeChatRequest): CoffeeChatRequest {
        val requestedAt = request.requestedAt.toUtc()
        val requestId =
            requireNotNull(
                dsl
                    .insertInto(COFFEE_CHAT_REQUESTS)
                    .set(COFFEE_CHAT_REQUESTS.COHORT_ID, request.cohortId.value)
                    .set(COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID, request.requesterId.value)
                    .set(COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID, request.receiverId.value)
                    .set(COFFEE_CHAT_REQUESTS.STATUS, request.status.name)
                    .set(COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT, request.statusChangedAt.toUtc())
                    .set(COFFEE_CHAT_REQUESTS.STORY, request.story)
                    .set(COFFEE_CHAT_REQUESTS.PLACE_NAME, request.place.name)
                    .set(COFFEE_CHAT_REQUESTS.PLACE_ADDRESS, request.place.address)
                    .set(COFFEE_CHAT_REQUESTS.PLACE_MAP_URL, request.place.mapUrl)
                    .set(COFFEE_CHAT_REQUESTS.OPEN_CHAT_URL, request.openChatUrl.value)
                    .set(COFFEE_CHAT_REQUESTS.CURRENT_ROUND_NO, request.currentRoundNo)
                    .set(COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT, request.responseDueAt.toUtc())
                    .set(COFFEE_CHAT_REQUESTS.REQUEST_KEY, request.requestKey?.value)
                    .set(COFFEE_CHAT_REQUESTS.REQUESTED_AT, requestedAt)
                    .set(COFFEE_CHAT_REQUESTS.CREATED_AT, requestedAt)
                    .set(COFFEE_CHAT_REQUESTS.UPDATED_AT, requestedAt)
                    .returningResult(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID)
                    .fetchOne(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID),
            ) { "coffee chat request id was not generated" }
        val round = request.firstRound
        dsl
            .insertInto(COFFEE_CHAT_REQUEST_ROUNDS)
            .set(COFFEE_CHAT_REQUEST_ROUNDS.COFFEE_CHAT_REQUEST_ID, requestId)
            .set(COFFEE_CHAT_REQUEST_ROUNDS.ROUND_NO, round.roundNo)
            .set(COFFEE_CHAT_REQUEST_ROUNDS.PROPOSER_MEMBER_ID, round.proposerId.value)
            .set(COFFEE_CHAT_REQUEST_ROUNDS.RESPONDER_MEMBER_ID, round.responderId.value)
            .set(COFFEE_CHAT_REQUEST_ROUNDS.FIRST_PROPOSED_AT, round.firstProposedAt.toUtc())
            .set(COFFEE_CHAT_REQUEST_ROUNDS.SECOND_PROPOSED_AT, round.secondProposedAt.toUtc())
            .set(COFFEE_CHAT_REQUEST_ROUNDS.RESPONSE_DUE_AT, round.responseDueAt.toUtc())
            .set(COFFEE_CHAT_REQUEST_ROUNDS.CREATED_AT, requestedAt)
            .execute()
        return request.withId(CoffeeChatRequestId(requestId))
    }

    override fun findByRequesterIdAndRequestKey(
        requesterId: MemberId,
        requestKey: CoffeeChatRequestKey,
    ): CoffeeChatRequest? =
        dsl
            .select()
            .from(COFFEE_CHAT_REQUESTS)
            .join(COFFEE_CHAT_REQUEST_ROUNDS)
            .on(COFFEE_CHAT_REQUEST_ROUNDS.COFFEE_CHAT_REQUEST_ID.eq(COFFEE_CHAT_REQUESTS.COFFEE_CHAT_REQUEST_ID))
            .and(COFFEE_CHAT_REQUEST_ROUNDS.ROUND_NO.eq(CoffeeChatProposalRound.FIRST_ROUND_NO))
            .where(COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID.eq(requesterId.value))
            .and(COFFEE_CHAT_REQUESTS.REQUEST_KEY.eq(requestKey.value))
            .fetchOne { record ->
                val request = record.into(COFFEE_CHAT_REQUESTS)
                val round = record.into(COFFEE_CHAT_REQUEST_ROUNDS)
                CoffeeChatRequest.restore(
                    id = CoffeeChatRequestId(requireNotNull(request.coffeeChatRequestId)),
                    cohortId = CohortId(requireNotNull(request.cohortId)),
                    requesterId = MemberId(requireNotNull(request.requesterMemberId)),
                    receiverId = MemberId(requireNotNull(request.receiverMemberId)),
                    status = CoffeeChatRequestStatus.valueOf(requireNotNull(request.status)),
                    statusChangedAt = requireNotNull(request.statusChangedAt).toInstant(),
                    story = requireNotNull(request.story),
                    place =
                        CoffeeChatPlace.restore(
                            name = requireNotNull(request.placeName),
                            address = requireNotNull(request.placeAddress),
                            mapUrl = requireNotNull(request.placeMapUrl),
                        ),
                    openChatUrl = CoffeeChatOpenChatUrl.restore(requireNotNull(request.openChatUrl)),
                    requestKey = request.requestKey?.let(CoffeeChatRequestKey::restore),
                    requestedAt = requireNotNull(request.requestedAt).toInstant(),
                    currentRoundNo = requireNotNull(request.currentRoundNo),
                    responseDueAt = requireNotNull(request.responseDueAt).toInstant(),
                    firstRound =
                        CoffeeChatProposalRound(
                            roundNo = requireNotNull(round.roundNo),
                            proposerId = MemberId(requireNotNull(round.proposerMemberId)),
                            responderId = MemberId(requireNotNull(round.responderMemberId)),
                            firstProposedAt = requireNotNull(round.firstProposedAt).toInstant(),
                            secondProposedAt = requireNotNull(round.secondProposedAt).toInstant(),
                            responseDueAt = requireNotNull(round.responseDueAt).toInstant(),
                        ),
                )
            }

    override fun findSentHistory(
        requesterId: MemberId,
        cohortId: CohortId,
        targetId: MemberId,
    ): List<CoffeeChatSentRequest> =
        dsl
            .select(
                COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID,
                COFFEE_CHAT_REQUESTS.STATUS,
                COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT,
                COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT,
            )
            .from(COFFEE_CHAT_REQUESTS)
            .where(sentBy(requesterId))
            .and(COFFEE_CHAT_REQUESTS.COHORT_ID.eq(cohortId.value))
            .and(
                COFFEE_CHAT_REQUESTS.STATUS.eq(CoffeeChatRequestStatus.PENDING.name)
                    .or(
                        COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID.eq(targetId.value)
                            .and(COFFEE_CHAT_REQUESTS.STATUS.`in`(CLOSED_WITH_REAPPLY_WAIT)),
                    ),
            )
            .fetch { record ->
                CoffeeChatSentRequest(
                    receiverId = MemberId(requireNotNull(record[COFFEE_CHAT_REQUESTS.RECEIVER_MEMBER_ID])),
                    status = CoffeeChatRequestStatus.valueOf(requireNotNull(record[COFFEE_CHAT_REQUESTS.STATUS])),
                    statusChangedAt = requireNotNull(record[COFFEE_CHAT_REQUESTS.STATUS_CHANGED_AT]).toInstant(),
                    responseDueAt = requireNotNull(record[COFFEE_CHAT_REQUESTS.RESPONSE_DUE_AT]).toInstant(),
                )
            }

    /**
     * 이력 판정이 보는 신청의 방향. 지금은 신청자가 **보낸** 신청만 본다.
     * 상대가 나에게 보낸 대기 신청이 있을 때도 막을지(교차 신청)는 기획에서 아직 정하지 않았다.
     * 막기로 정해지면 이 조건 한 곳에 반대 방향을 더한다.
     */
    private fun sentBy(requesterId: MemberId): Condition =
        COFFEE_CHAT_REQUESTS.REQUESTER_MEMBER_ID.eq(requesterId.value)

    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(this, ZoneOffset.UTC)

    private fun LocalDateTime.toInstant(): Instant = toInstant(ZoneOffset.UTC)

    companion object {
        /** 재신청 제한(7일)이 걸리는 종료 상태. 취소처럼 제한을 걸지 않는 상태는 넣지 않는다. */
        private val CLOSED_WITH_REAPPLY_WAIT =
            listOf(CoffeeChatRequestStatus.REJECTED.name, CoffeeChatRequestStatus.EXPIRED.name)
    }
}
