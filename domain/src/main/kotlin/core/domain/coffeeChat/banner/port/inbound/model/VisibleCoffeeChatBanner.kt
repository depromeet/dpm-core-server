package core.domain.coffeeChat.banner.port.inbound.model

import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import java.time.Instant

/**
 * 홈에 바로 그릴 수 있는 노출 중 배너. [imageUrl] 은 만료 시각이 있는 읽기 URL 이며 URL 자체가 권한이라
 * 로그와 toString 에 남기지 않는다.
 */
class VisibleCoffeeChatBanner(
    val id: CoffeeChatBannerId,
    val imageUrl: String,
    val imageUrlExpiresAt: Instant,
    val text: String,
    val linkUrl: String,
) {
    override fun toString(): String = "VisibleCoffeeChatBanner(id=$id, imageUrlExpiresAt=$imageUrlExpiresAt)"
}
