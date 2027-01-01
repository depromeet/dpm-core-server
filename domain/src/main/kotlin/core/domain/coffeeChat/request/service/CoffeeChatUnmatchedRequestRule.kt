package core.domain.coffeeChat.request.service

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import java.time.Instant

/**
 * 히스토리의 "성사되지 않은 신청"에 들어가는 신청과, 그 신청이 끝난 시각을 정하는 규칙.
 *
 * 성사되지 않은 신청은 보여 줄 상태([CoffeeChatRequest.statusAt])가 거절·만료·철회인 신청이다.
 * 응답 기한이 지난 대기 신청은 상태를 바꾸는 배치가 돌기 전이라도 만료로 들어간다.
 * 응답을 기다리는 신청(신청함)과 확정된 약속(예정된 약속·만남 기록)은 들어가지 않는다. 만난 횟수에도 세지 않는다.
 *
 * 끝난 시각은 목록의 정렬 기준이다.
 * - 거절·철회: 그 상태가 된 시각
 * - 만료: 응답 기한. 상태를 바꾸는 배치가 언제 돌았는지와 무관하게 같은 값이라, 배치 전후로 목록의 순서가 바뀌지 않는다.
 *   재신청 제한을 세기 시작하는 시각([core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest.closedAt])과도 같다.
 *
 * 저장소의 목록 조회는 이 규칙과 같은 조건·정렬 값을 SQL 로 쓴다([CLOSED_AT_STATUS_CHANGE], [CLOSED_AT_RESPONSE_DUE]).
 * 확정된 약속의 취소 같은 새 상태가 생기면 여기에 넣을지 따로 정해야 한다. 정하기 전에는 목록에 들어가지 않는다.
 */
object CoffeeChatUnmatchedRequestRule {
    /** 그 상태가 된 시각([CoffeeChatRequest.statusChangedAt])에 끝난 것으로 보는 저장 상태. */
    val CLOSED_AT_STATUS_CHANGE: Set<CoffeeChatRequestStatus> =
        setOf(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestStatus.WITHDRAWN)

    /**
     * 응답 기한([CoffeeChatRequest.responseDueAt])에 끝난 것으로 보는 저장 상태.
     * 저장 상태가 대기인 신청은 응답 기한이 지났을 때만 여기에 해당한다.
     */
    val CLOSED_AT_RESPONSE_DUE: Set<CoffeeChatRequestStatus> = setOf(CoffeeChatRequestStatus.EXPIRED)

    /**
     * [request] 가 [now] 에 성사되지 않은 신청이면 끝난 시각, 아니면 null.
     */
    fun closedAt(
        request: CoffeeChatRequest,
        now: Instant,
    ): Instant? =
        when (request.statusAt(now)) {
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.WITHDRAWN,
            -> request.statusChangedAt
            CoffeeChatRequestStatus.EXPIRED -> request.responseDueAt
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.CONFIRMED,
            -> null
        }

    /** [request] 가 [now] 에 성사되지 않은 신청인지. */
    fun isUnmatched(
        request: CoffeeChatRequest,
        now: Instant,
    ): Boolean = closedAt(request, now) != null
}
