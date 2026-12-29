package core.application.coffeeChat.banner.presentation.response

import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "홈에 노출할 커피챗 배너 목록. 표시 순서대로 최대 3개이며 없으면 빈 배열이다")
class CoffeeChatBannersResponse(
    @field:Schema(description = "배너 리스트")
    val banners: List<CoffeeChatBannerResponse>,
) {
    companion object {
        fun from(banners: List<VisibleCoffeeChatBanner>): CoffeeChatBannersResponse =
            CoffeeChatBannersResponse(banners = banners.map(CoffeeChatBannerResponse::from))
    }
}
