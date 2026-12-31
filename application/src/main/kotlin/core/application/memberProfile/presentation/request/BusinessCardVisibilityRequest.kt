package core.application.memberProfile.presentation.request

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import core.application.coffeeChat.setting.presentation.request.StrictBooleanDeserializer
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "내 명함 공개 여부 변경 요청")
data class BusinessCardVisibilityRequest(
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않는다. 이름과 설명을 getter 에 직접 붙인다.
    @get:JsonProperty("isPublic")
    @param:JsonDeserialize(using = StrictBooleanDeserializer::class)
    @field:NotNull(message = "isPublic 은 필수입니다")
    @get:Schema(description = "공개하려면 true, 비공개로 두려면 false. JSON boolean 만 받는다(1, \"true\" 는 400)", example = "true")
    val isPublic: Boolean?,
)
