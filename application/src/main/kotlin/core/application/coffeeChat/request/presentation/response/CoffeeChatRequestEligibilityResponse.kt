package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(
    description =
        "로그인한 회원이 이 디퍼에게 지금 커피챗을 신청할 수 있는지. 조회 시점의 값이며 신청할 때 서버가 다시 판정한다",
)
data class CoffeeChatRequestEligibilityResponse(
    @field:Schema(description = "신청할 수 있으면 true")
    val requestable: Boolean,
    @field:Schema(
        description =
            "신청할 수 없는 이유. 신청할 수 있으면 null. " +
                "SELF: 본인, REQUESTER_BUSINESS_CARD_NOT_REGISTERED: 로그인한 회원이 명함을 등록하지 않음, " +
                "TARGET_NOT_ELIGIBLE: 상대가 현재 기수 활동 회원이 아니거나 명함을 등록하지 않았거나 비공개로 둠, " +
                "TARGET_CLOSED: 상대가 커피챗을 열어 두지 않음, " +
                "ALREADY_PENDING_TO_TARGET: 이 상대에게 보낸 신청이 응답 대기 중, " +
                "REAPPLY_COOLDOWN: 이 상대에게 보낸 신청이 거절·만료된 뒤 7일이 지나지 않음, " +
                "SENT_PENDING_LIMIT_REACHED: 보낸 대기 신청이 이미 3건. " +
                "대기·거절·만료는 기수와 무관하게 내가 보낸 신청 전체로 따지고, 응답 기한이 지난 대기 신청은 만료로 본다. " +
                "값이 늘어날 수 있으므로 모르는 값은 신청할 수 없음으로 처리한다",
        nullable = true,
    )
    val blockReason: CoffeeChatRequestBlockReason?,
    @field:Schema(
        description =
            "다시 신청할 수 있게 되는 시각(UTC, ISO-8601). blockReason 이 REAPPLY_COOLDOWN 일 때만 값이 있다. " +
                "거절된 시각 또는 응답 기한에서 7일 뒤이며, 이 시각부터 다시 신청할 수 있다",
        nullable = true,
    )
    val reapplyAvailableAt: Instant?,
) {
    companion object {
        fun from(eligibility: CoffeeChatRequestEligibility): CoffeeChatRequestEligibilityResponse =
            CoffeeChatRequestEligibilityResponse(
                requestable = eligibility.isRequestable,
                blockReason = eligibility.blockReason,
                reapplyAvailableAt = eligibility.reapplyAvailableAt,
            )
    }
}
