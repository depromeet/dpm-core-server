package core.application.coffeeChat.banner.presentation.response

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "운영진 관리용 커피챗 배너 목록. 현재 기수의 배너를 노출 전·종료된 것까지 표시 순서대로 담는다")
data class CoffeeChatBannerManagementListResponse(
    @field:Schema(description = "배너 리스트")
    val banners: List<CoffeeChatBannerManagementResponse>,
) {
    companion object {
        fun from(banners: List<CoffeeChatBanner>): CoffeeChatBannerManagementListResponse =
            CoffeeChatBannerManagementListResponse(banners = banners.map(CoffeeChatBannerManagementResponse::from))
    }
}
