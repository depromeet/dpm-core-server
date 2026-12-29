package core.application.coffeeChat.banner.presentation.response

import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "홈에 노출할 커피챗 배너 하나")
class CoffeeChatBannerResponse(
    @field:Schema(description = "배너 ID", example = "3")
    val bannerId: Long,
    @field:Schema(description = "배너 이미지 읽기 URL. imageUrlExpiresAt 이후에는 쓸 수 없어 다시 조회해야 한다")
    val imageUrl: String,
    @field:Schema(description = "imageUrl 만료 시각(UTC)", example = "2026-12-29T04:01:00Z")
    val imageUrlExpiresAt: Instant,
    @field:Schema(description = "배너 문구", example = "커피챗 후기 남기고 선물 받기")
    val text: String,
    @field:Schema(description = "배너를 눌렀을 때 이동할 https 주소", example = "https://example.com/events/coffee-chat")
    val linkUrl: String,
) {
    // imageUrl 은 그 자체가 읽기 권한이라 로그에 남지 않게 한다.
    override fun toString(): String =
        "CoffeeChatBannerResponse(bannerId=$bannerId, imageUrlExpiresAt=$imageUrlExpiresAt)"

    companion object {
        fun from(banner: VisibleCoffeeChatBanner): CoffeeChatBannerResponse =
            CoffeeChatBannerResponse(
                bannerId = banner.id.value,
                imageUrl = banner.imageUrl,
                imageUrlExpiresAt = banner.imageUrlExpiresAt,
                text = banner.text,
                linkUrl = banner.linkUrl,
            )
    }
}
