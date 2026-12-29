package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "성사되지 않은 신청 목록의 한 페이지. 거절·만료·철회된 신청이며 끝난 시각이 늦은 순이다")
data class CoffeeChatUnmatchedRequestsResponse(
    @field:Schema(description = "성사되지 않은 신청 수. 페이지와 무관하다. 만난 횟수에는 들어가지 않는다", example = "4")
    val totalCount: Long,
    @field:Schema(description = "이 페이지의 신청. 대상이 없으면 빈 배열")
    val requests: List<CoffeeChatUnmatchedRequestResponse>,
    @field:Schema(description = "다음 페이지가 있는지 여부", example = "false")
    val hasNext: Boolean,
    @field:Schema(
        description = "다음 페이지를 요청할 때 cursor 로 그대로 보내는 값. 다음 페이지가 없으면 null",
        example = "MTc5ODUwMjQwMDAwMDAwMDoxNTI",
        nullable = true,
    )
    val nextCursor: String?,
)

/**
 * 성사되지 않은 신청 한 건. 거절 사유와 오픈채팅 링크는 필드 자체를 두지 않는다.
 */
@Schema(description = "성사되지 않은 신청 한 건")
data class CoffeeChatUnmatchedRequestResponse(
    @field:Schema(description = "신청 ID. 상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다", example = "31")
    val requestId: Long,
    @field:Schema(
        description =
            "끝난 상태. REJECTED: 응답할 회원이 거절, EXPIRED: 응답 기한까지 응답이 없었음, WITHDRAWN: 신청한 회원이 철회. " +
                "응답 기한이 지난 대기 신청은 EXPIRED 로 내려간다. 값이 늘어날 수 있다",
    )
    val status: CoffeeChatRequestStatus,
    @field:Schema(description = "처음 신청한 방향. SENT: 내가 보낸 신청, RECEIVED: 내가 받은 신청. WITHDRAWN 은 SENT 이면 내가 철회한 것이다")
    val direction: CoffeeChatRequestDirection,
    @field:Schema(
        description =
            "마지막 회차에 응답할 회원이 나였는지. REJECTED 에서 true 이면 내가 거절한 것이고 false 이면 상대가 거절한 것이다. " +
                "EXPIRED 에서 true 이면 내가 응답하지 않은 것이고 false 이면 상대가 응답하지 않은 것이다",
        example = "false",
    )
    val currentResponder: Boolean,
    @field:Schema(description = "상대 회원. 이름과 파트는 응답 시점의 프로필이다")
    val counterpart: CoffeeChatRequestMemberResponse,
    @field:Schema(description = "신청 시각(UTC, ISO-8601)")
    val requestedAt: Instant,
    @field:Schema(description = "끝난 시각(UTC, ISO-8601). 거절·철회는 그렇게 된 시각, 만료는 응답 기한이다. 목록은 이 값이 늦은 순이다")
    val closedAt: Instant,
    @field:Schema(
        description =
            "같은 상대에게 다시 신청할 수 있게 되는 시각(UTC, ISO-8601). 내가 보낸 신청이 거절됐거나 만료됐을 때만 내려간다" +
                "(끝난 시각에서 7일 뒤). 이미 지난 시각도 그대로 내려간다. 신청 상세의 reapplyAvailableAt 과 같은 값이다. " +
                "받은 신청이거나 철회한 신청이면 null",
        nullable = true,
    )
    val reapplyAvailableAt: Instant?,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            counterpart: CoffeeChatCounterpart,
            closedAt: Instant,
            reapplyAvailableAt: Instant?,
            now: Instant,
        ): CoffeeChatUnmatchedRequestResponse =
            CoffeeChatUnmatchedRequestResponse(
                requestId = request.requireId().value,
                status = request.statusAt(now),
                direction = request.directionFor(viewerId),
                currentResponder = request.isCurrentResponder(viewerId),
                counterpart = counterpart.toResponse(),
                requestedAt = request.requestedAt,
                closedAt = closedAt,
                reapplyAvailableAt = reapplyAvailableAt,
            )
    }
}
