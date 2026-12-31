package core.application.coffeeChat.request.presentation.response

import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.domain.coffeeChat.request.aggregate.CoffeeChatProposalRound
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/**
 * 당사자 한 명이 본 신청 상세. 같은 신청이라도 보는 회원에 따라 방향·상대·가능한 행동이 다르다.
 *
 * 노출 규칙
 * - 오픈채팅 링크는 일정이 확정된 상태에서만 채운다. 그 밖의 상태에서는 null 이다.
 * - 거절 사유는 필드 자체를 두지 않는다.
 * - 재신청 가능 시각은 신청한 회원에게, 거절·만료된 신청에서만 채운다.
 */
@Schema(description = "커피챗 신청 상세. 신청한 회원과 받은 회원만 볼 수 있다")
data class CoffeeChatRequestDetailResponse(
    @field:Schema(description = "신청 ID", example = "31")
    val requestId: Long,
    @field:Schema(
        description =
            "신청 상태. 응답 기한이 지난 대기 신청은 EXPIRED 로 내려간다. " +
                "PENDING: 응답 대기, CONFIRMED: 일정 확정, REJECTED: 거절, EXPIRED: 기한 만료, WITHDRAWN: 신청자가 철회. " +
                "값이 늘어날 수 있다",
    )
    val status: CoffeeChatRequestStatus,
    @field:Schema(description = "처음 신청한 방향. SENT: 내가 보낸 신청, RECEIVED: 내가 받은 신청. 회차가 바뀌어도 달라지지 않는다")
    val direction: CoffeeChatRequestDirection,
    @field:Schema(description = "지금 회차의 일정 제안. 응답은 이 회차의 후보로만 할 수 있다")
    val currentRound: CoffeeChatRequestRoundResponse,
    @field:Schema(
        description =
            "지금 회차에 응답할 회원이 나인지. 신청 방향과는 별개의 값이다. " +
                "끝난 신청에서도 마지막 회차 기준으로 내려가므로, 지금 응답할 수 있는지는 availableActions 로 판단한다",
    )
    val currentResponder: Boolean,
    @field:Schema(
        description =
            "내가 지금 할 수 있는 행동. ACCEPT: 후보 하나를 골라 확정, REJECT: 거절, WITHDRAW: 철회, NUDGE: 콕 찌르기. " +
                "응답 대기 중일 때만 값이 있다. 두 후보가 모두 지났으면 ACCEPT 는 빠진다. " +
                "NUDGE 는 내가 보낸 신청이고 신청 후 48시간이 지났으며 아직 찌르지 않았을 때만 있다. " +
                "신청의 상태·회차·후보 일시와 찌른 기록으로 정한 화면 표시용 값이다. 두 사람의 현재 기수 활동 자격과 " +
                "확정 일정 충돌은 반영하지 않으며, 수락 요청 때 서버가 다시 검사해 ACCEPT 가 있어도 " +
                "COFFEE_CHAT_REQUEST-409-11·409-12, MEMBER-404-04 로 거절될 수 있다. 값이 늘어날 수 있다",
    )
    val availableActions: List<CoffeeChatRequestAction>,
    @field:Schema(description = "상대 회원")
    val counterpart: CoffeeChatRequestCounterpartResponse,
    @field:Schema(description = "신청자가 남긴 이야기")
    val story: String,
    @field:Schema(description = "만날 장소")
    val place: CoffeeChatRequestPlaceResponse,
    @field:Schema(description = "신청 시각(UTC, ISO-8601)")
    val requestedAt: Instant,
    @field:Schema(description = "확정된 약속의 시작 시각(UTC, ISO-8601). 확정 전에는 null", nullable = true)
    val confirmedStartAt: Instant?,
    @field:Schema(
        description = "카카오톡 오픈채팅 링크. 일정이 확정된 상태(CONFIRMED)에서만 내려가고 그 밖에는 null 이다",
        nullable = true,
    )
    val openChatUrl: String?,
    @field:Schema(
        description =
            "같은 상대에게 다시 신청할 수 있게 되는 시각(UTC, ISO-8601). 내가 보낸 신청이 거절됐거나 만료됐을 때만 내려간다" +
                "(거절은 거절 시각, 만료는 응답 기한에서 7일 뒤). 이미 지난 시각도 그대로 내려간다. " +
                "이 신청 한 건을 기준으로 한 값이며, 지금 실제로 신청할 수 있는지는 디퍼 명함 상세의 requestEligibility 가 기준이다. " +
                "받은 신청이거나 그 밖의 상태에서는 null",
        nullable = true,
    )
    val reapplyAvailableAt: Instant?,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            counterpart: MemberProfile,
            counterpartBusinessCard: BusinessCardResponse?,
            reapplyAvailableAt: Instant?,
            availableActions: List<CoffeeChatRequestAction>,
            now: Instant,
        ): CoffeeChatRequestDetailResponse =
            CoffeeChatRequestDetailResponse(
                requestId = request.requireId().value,
                status = request.statusAt(now),
                direction = request.directionFor(viewerId),
                currentRound = CoffeeChatRequestRoundResponse.from(request.currentRound),
                currentResponder = request.isCurrentResponder(viewerId),
                availableActions = availableActions,
                counterpart =
                    CoffeeChatRequestCounterpartResponse(
                        memberId = counterpart.memberId,
                        name = counterpart.name,
                        part = counterpart.part,
                        businessCard = counterpartBusinessCard,
                    ),
                story = request.story,
                place =
                    CoffeeChatRequestPlaceResponse(
                        name = request.place.name,
                        address = request.place.address,
                        naverMapUrl = request.place.mapUrl,
                    ),
                requestedAt = request.requestedAt,
                confirmedStartAt = request.confirmedStartAt,
                openChatUrl = request.openChatUrlFor(viewerId)?.value,
                reapplyAvailableAt = reapplyAvailableAt,
            )
    }
}

@Schema(description = "일정 제안 한 회차")
data class CoffeeChatRequestRoundResponse(
    @field:Schema(description = "회차 번호. 최초 신청이 1 이다", example = "1")
    val roundNo: Int,
    @field:Schema(description = "첫 번째 후보 일시(UTC, ISO-8601). 제안한 회원이 보낸 순서 그대로다")
    val firstProposedAt: Instant,
    @field:Schema(description = "두 번째 후보 일시(UTC, ISO-8601)")
    val secondProposedAt: Instant,
    @field:Schema(description = "이 회차의 응답 기한(UTC, ISO-8601). 이 시각부터는 응답할 수 없고 만료로 본다")
    val responseDueAt: Instant,
) {
    companion object {
        fun from(round: CoffeeChatProposalRound): CoffeeChatRequestRoundResponse =
            CoffeeChatRequestRoundResponse(
                roundNo = round.roundNo,
                firstProposedAt = round.firstProposedAt,
                secondProposedAt = round.secondProposedAt,
                responseDueAt = round.responseDueAt,
            )
    }
}

@Schema(description = "신청의 상대 회원. 이름과 파트는 응답 시점의 프로필이다")
data class CoffeeChatRequestCounterpartResponse(
    @field:Schema(description = "회원 ID", example = "42")
    val memberId: Long,
    @field:Schema(description = "이름")
    val name: String,
    @field:Schema(description = "파트. 미배정이면 null", nullable = true)
    val part: MemberPart?,
    @field:Schema(
        description =
            "상대의 명함. 디퍼 명함 조회(GET /v1/members/{memberId}/profile/business-card)와 같은 내용이다. " +
                "그 조회로 볼 수 없는 명함이면 null 이다" +
                "(상대가 명함을 등록하지 않았거나 비공개로 둠, 조회하는 회원이나 상대가 지금은 현재 기수 활동 회원이 아님, 활성 기수가 없음)",
        nullable = true,
    )
    val businessCard: BusinessCardResponse?,
)
