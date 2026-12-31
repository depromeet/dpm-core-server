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
                "TARGET_CLOSED: 상대가 커피챗을 열어 두지 않음. " +
                "신청 기능이 추가되면 값이 늘어난다(보낸 대기 3건, 같은 상대 대기 중, 거절·만료 후 7일 이내). " +
                "모르는 값은 신청할 수 없음으로 처리한다",
        nullable = true,
    )
    val blockReason: CoffeeChatRequestBlockReason?,
    @field:Schema(
        description =
            "다시 신청할 수 있게 되는 시각(UTC, ISO-8601). 시간이 지나면 풀리는 제한일 때만 값이 있다. " +
                "그런 제한(거절·만료 후 7일)은 신청 기능과 함께 추가되며 그 전에는 항상 null 이다",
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
