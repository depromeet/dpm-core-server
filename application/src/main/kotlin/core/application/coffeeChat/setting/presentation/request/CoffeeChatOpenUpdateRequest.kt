package core.application.coffeeChat.setting.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 열어두기 변경 요청")
data class CoffeeChatOpenUpdateRequest(
    @field:NotNull(message = "isOpen 은 필수입니다")
    @field:Schema(description = "true 면 열고 false 면 닫는다", example = "true")
    val isOpen: Boolean?,
)
