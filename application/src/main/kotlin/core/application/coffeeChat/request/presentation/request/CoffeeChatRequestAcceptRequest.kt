package core.application.coffeeChat.request.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 신청 수락 요청")
data class CoffeeChatRequestAcceptRequest(
    @field:NotNull(message = "selectedProposedAt 은 필수입니다")
    @field:Schema(
        description =
            "확정할 후보 일시. 상세 조회의 currentRound 에 있는 두 후보 중 하나와 같은 순간이어야 한다. " +
                "UTC 오프셋을 포함한 ISO-8601 문자열이며(예: +09:00 또는 Z) 오프셋이 없는 값은 400 이다. " +
                "어떤 오프셋으로 보내도 같은 순간이면 같은 후보로 본다",
        example = "2027-01-04T19:00:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val selectedProposedAt: String?,
)
