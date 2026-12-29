package core.application.coffeeChat.talkMenu.presentation.request

import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import core.application.coffeeChat.setting.presentation.request.StrictBooleanDeserializer
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "토크 메뉴 선택 상태 변경 요청. 바꾸고 싶은 최종 상태를 보낸다")
data class CoffeeChatTalkMenuSelectRequest(
    @param:JsonDeserialize(using = StrictBooleanDeserializer::class)
    @field:NotNull(message = "selected 는 필수입니다")
    @field:Schema(
        description = "true 면 이 메뉴를 고른 상태로, false 면 고르지 않은 상태로 만든다. JSON boolean 만 받는다(1, \"true\" 는 400)",
        example = "true",
    )
    val selected: Boolean?,
)
