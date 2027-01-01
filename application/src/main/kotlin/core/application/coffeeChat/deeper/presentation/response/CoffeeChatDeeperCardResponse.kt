package core.application.coffeeChat.deeper.presentation.response

import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestEligibilityResponse
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimeResponse
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "디퍼 한 명의 명함과 커피챗 정보(가능한 시간, 신청 가능 여부)")
data class CoffeeChatDeeperCardResponse(
    @field:Schema(description = "명함. 디퍼 명함 조회(GET /v1/members/{memberId}/profile/business-card)와 같은 내용이다")
    val businessCard: BusinessCardResponse,
    @field:Schema(
        description =
            "이 디퍼가 등록한 커피챗 가능한 시간 줄(저장한 순서). 커피챗을 열어 두지 않았으면 빈 리스트다. " +
                "이미 잡힌 약속을 뺀 값이 아니라 등록한 주간 시간 그대로다",
    )
    val availableTimes: List<CoffeeChatAvailableTimeResponse>,
    val requestEligibility: CoffeeChatRequestEligibilityResponse,
) {
    companion object {
        fun of(
            businessCard: BusinessCardResponse,
            availableTimes: List<CoffeeChatAvailableTime>,
            eligibility: CoffeeChatRequestEligibility,
        ): CoffeeChatDeeperCardResponse =
            CoffeeChatDeeperCardResponse(
                businessCard = businessCard,
                availableTimes = availableTimes.map(CoffeeChatAvailableTimeResponse::from),
                requestEligibility = CoffeeChatRequestEligibilityResponse.from(eligibility),
            )
    }
}
