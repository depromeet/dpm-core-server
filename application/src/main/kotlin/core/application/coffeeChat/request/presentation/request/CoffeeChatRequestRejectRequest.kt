package core.application.coffeeChat.request.presentation.request

import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 신청 거절 요청. 사유는 저장만 하며 신청자에게 보여 주지 않는다")
data class CoffeeChatRequestRejectRequest(
    @field:NotNull(message = "reason 은 필수입니다")
    @field:Schema(
        description =
            "거절 사유. SCHEDULE_MISMATCH: 일정이 맞지 않음, NO_CAPACITY: 여유가 없음, " +
                "DIFFERENT_INTEREST: 관심 주제가 다름, CUSTOM: 직접 입력",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val reason: CoffeeChatRejectReason?,
    @field:Schema(
        description =
            "직접 입력한 사유 글. reason 이 CUSTOM 일 때만 보내며 이때는 필수다. 1 ~ 300자이고 공백만으로는 보낼 수 없다. " +
                "글자 수는 유니코드 코드포인트로 세고 앞뒤 공백을 다듬지 않고 그대로 저장한다. " +
                "다른 사유에 이 값을 보내면(빈 문자열 포함) 400 이다",
        example = "이번 달은 프로젝트 마감이라 시간이 나지 않아요.",
        nullable = true,
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val detail: String? = null,
)
