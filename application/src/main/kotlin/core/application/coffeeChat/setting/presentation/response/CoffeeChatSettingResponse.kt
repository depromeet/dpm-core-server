package core.application.coffeeChat.setting.presentation.response

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "본인 커피챗 설정")
data class CoffeeChatSettingResponse(
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않아 getter 에 붙인다.
    @get:Schema(description = "커피챗을 열어 두었는지. 이번 기수에 설정을 저장한 적이 없으면 false")
    val isOpen: Boolean,
    @field:Schema(description = "가능한 시간 줄 목록. 저장한 순서대로 반환된다")
    val availableTimes: List<CoffeeChatAvailableTimeResponse>,
) {
    companion object {
        fun from(setting: CoffeeChatSetting): CoffeeChatSettingResponse =
            CoffeeChatSettingResponse(
                isOpen = setting.isOpen,
                availableTimes = setting.availableTimes.map(CoffeeChatAvailableTimeResponse::from),
            )
    }
}
