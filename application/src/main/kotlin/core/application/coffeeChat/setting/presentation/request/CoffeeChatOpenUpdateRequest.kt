package core.application.coffeeChat.setting.presentation.request

import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 열어두기 변경 요청")
data class CoffeeChatOpenUpdateRequest(
    @param:JsonDeserialize(using = StrictBooleanDeserializer::class)
    @field:NotNull(message = "isOpen 은 필수입니다")
    @field:Schema(description = "true 면 열고 false 면 닫는다. JSON boolean 만 받는다(1, \"true\" 는 400)", example = "true")
    val isOpen: Boolean?,
)
