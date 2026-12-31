package core.application.coffeeChat.setting.presentation.response

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "커피챗 가능한 시간 교체 결과")
data class CoffeeChatAvailableTimesReplaceResponse(
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않아 getter 에 붙인다.
    @get:Schema(description = "교체한 뒤의 열어두기 값")
    val isOpen: Boolean,
    @field:Schema(
        description =
            "열려 있던 커피챗이 가능한 시간을 전부 지운 탓에 자동으로 닫혔으면 true. " +
                "isOpen 을 생략하거나 null 로 보낸 요청에서만 true 가 될 수 있고, isOpen 을 false 로 함께 보내 닫았다면 false 다",
    )
    val autoClosed: Boolean,
    @field:Schema(description = "저장된 가능한 시간 줄 목록")
    val availableTimes: List<CoffeeChatAvailableTimeResponse>,
) {
    companion object {
        fun from(replacement: CoffeeChatSetting.AvailableTimesReplacement): CoffeeChatAvailableTimesReplaceResponse =
            CoffeeChatAvailableTimesReplaceResponse(
                isOpen = replacement.setting.isOpen,
                autoClosed = replacement.autoClosed,
                availableTimes = replacement.setting.availableTimes.map(CoffeeChatAvailableTimeResponse::from),
            )
    }
}
