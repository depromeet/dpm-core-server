package core.application.coffeeChat.setting.presentation.request

import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import core.application.common.converter.StrictBooleanDeserializer
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 열어두기 변경 요청")
data class CoffeeChatOpenUpdateRequest(
    @param:JsonDeserialize(using = StrictBooleanDeserializer::class)
    @field:NotNull(message = "isOpen 은 필수입니다")
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않아 getter 에 붙인다.
    @get:Schema(description = "true 면 열고 false 면 닫는다. JSON boolean 만 받는다(1, \"true\" 는 400)", example = "true")
    val isOpen: Boolean?,
)
