package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatPendingRequestCounts
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "신청함 목록의 한 페이지. 응답을 기다리는 신청만 담으며 신청 시각이 늦은 순이다")
data class CoffeeChatPendingRequestsResponse(
    @field:Schema(description = "응답을 기다리는 신청 수. 고른 필터나 페이지와 무관하게 세 값을 모두 준다")
    val counts: CoffeeChatPendingRequestCountsResponse,
    @field:Schema(description = "이 페이지의 신청. 대상이 없으면 빈 배열")
    val requests: List<CoffeeChatPendingRequestResponse>,
    @field:Schema(description = "다음 페이지가 있는지 여부", example = "false")
    val hasNext: Boolean,
    @field:Schema(
        description = "다음 페이지를 요청할 때 cursor 로 그대로 보내는 값. 다음 페이지가 없으면 null",
        example = "MTc5ODUwMjQwMDAwMDAwMDoxNTI",
        nullable = true,
    )
    val nextCursor: String?,
)

@Schema(description = "응답을 기다리는 신청 수. 목록과 같은 기준(응답 기한이 지나지 않은 대기 신청)으로 센다")
data class CoffeeChatPendingRequestCountsResponse(
    @field:Schema(description = "받은 신청과 보낸 신청을 합한 수", example = "3")
    val all: Long,
    @field:Schema(description = "내가 받은 신청 수", example = "1")
    val received: Long,
    @field:Schema(description = "내가 보낸 신청 수", example = "2")
    val sent: Long,
) {
    companion object {
        fun from(counts: CoffeeChatPendingRequestCounts): CoffeeChatPendingRequestCountsResponse =
            CoffeeChatPendingRequestCountsResponse(all = counts.all, received = counts.received, sent = counts.sent)
    }
}

/**
 * 응답을 기다리는 신청 한 건. 오픈채팅 링크와 이야기는 필드 자체를 두지 않는다(링크는 확정 뒤에만, 이야기는 상세에서 본다).
 */
@Schema(description = "응답을 기다리는 신청 한 건")
data class CoffeeChatPendingRequestResponse(
    @field:Schema(description = "신청 ID. 상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다", example = "31")
    val requestId: Long,
    @field:Schema(description = "처음 신청한 방향. SENT: 내가 보낸 신청, RECEIVED: 내가 받은 신청. 회차가 바뀌어도 달라지지 않는다")
    val direction: CoffeeChatRequestDirection,
    @field:Schema(description = "상대 회원. 이름과 파트는 응답 시점의 프로필이다")
    val counterpart: CoffeeChatRequestMemberResponse,
    @field:Schema(description = "신청 시각(UTC, ISO-8601)")
    val requestedAt: Instant,
    @field:Schema(description = "지금 회차의 일정 제안. 두 후보 일시와 응답 기한이다")
    val currentRound: CoffeeChatRequestRoundResponse,
    @field:Schema(description = "지금 회차에 응답할 회원이 나인지. 신청 방향과는 별개의 값이다")
    val currentResponder: Boolean,
    @field:Schema(
        description =
            "내가 지금 할 수 있는 행동. ACCEPT: 후보 하나를 골라 확정, REJECT: 거절, WITHDRAW: 철회, " +
                "NUDGE: 응답할 회원을 콕 찌르기. " +
                "신청 상세·알림함의 availableActions 와 같은 판정이다. 두 후보가 모두 지났으면 ACCEPT 는 빠진다. " +
                "NUDGE 는 내가 보낸 신청에서 신청 후 48시간이 된 때부터, 지금 회차에서 아직 찌르지 않았을 때만 있다" +
                "(찌르고 나면 빠진다. 받은 신청에는 없다). " +
                "신청의 상태·회차·후보 일시와 찌른 기록으로 정한 화면 표시용 값이다. 두 사람의 현재 기수 활동 자격과 " +
                "확정 일정 충돌은 반영하지 않으며, 수락 요청 때 서버가 다시 검사해 ACCEPT 가 있어도 " +
                "COFFEE_CHAT_REQUEST-409-11·409-12, MEMBER-404-04 로 거절될 수 있다" +
                "(예: 상대가 탈퇴했으면 수락은 COFFEE_CHAT_REQUEST-409-11). 값이 늘어날 수 있다",
    )
    val availableActions: List<CoffeeChatRequestAction>,
    @field:Schema(
        description =
            "받은 회원이 이 신청을 열어 봤는지. 보낸 신청에서는 상대가 열람했는지, 받은 신청에서는 내가 열어 본 적이 있는지다. " +
                "POST /v1/coffee-chats/requests/{requestId}/view 로 남긴 최초 열람 기록이 기준이며 알림을 읽은 것과는 별개다",
        example = "false",
    )
    val viewedByReceiver: Boolean,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            counterpart: CoffeeChatCounterpart,
            availableActions: List<CoffeeChatRequestAction>,
        ): CoffeeChatPendingRequestResponse =
            CoffeeChatPendingRequestResponse(
                requestId = request.requireId().value,
                direction = request.directionFor(viewerId),
                counterpart = counterpart.toResponse(),
                requestedAt = request.requestedAt,
                currentRound = CoffeeChatRequestRoundResponse.from(request.currentRound),
                currentResponder = request.isCurrentResponder(viewerId),
                availableActions = availableActions,
                viewedByReceiver = request.firstViewedAt != null,
            )
    }
}
