package core.application.coffeeChat.setting.presentation.request

import com.fasterxml.jackson.databind.annotation.JsonDeserialize
import core.application.common.converter.StrictBooleanDeserializer
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull

@Schema(description = "커피챗 가능한 시간 전체 교체 요청. 보낸 목록으로 완전히 덮어쓴다(빈 목록이면 전부 삭제)")
data class CoffeeChatAvailableTimesReplaceRequest(
    @field:NotNull(message = "availableTimes 는 필수입니다")
    @field:Valid
    @field:Schema(description = "저장할 가능한 시간 줄 목록. 같은 요일에서 시간이 겹치면 안 된다")
    val availableTimes: List<CoffeeChatAvailableTimeRequest?>?,
    @param:JsonDeserialize(using = StrictBooleanDeserializer::class)
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않아 getter 에 붙인다.
    @get:Schema(
        description =
            "함께 저장할 열어두기 값. 생략하거나 null 이면 지금 값을 유지한다. " +
                "true 를 보내면 가능한 시간 저장과 열기를 한 번에 처리한다. JSON boolean 만 받는다(1, \"true\" 는 400)",
        example = "true",
        nullable = true,
    )
    val isOpen: Boolean? = null,
)
