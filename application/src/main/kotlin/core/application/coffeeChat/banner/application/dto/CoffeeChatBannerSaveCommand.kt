package core.application.coffeeChat.banner.application.dto

import core.domain.image.vo.ImageId
import java.time.Instant

/** 배너 등록·수정에 쓰는 값. 수정은 모든 값을 이 내용으로 바꾼다. */
data class CoffeeChatBannerSaveCommand(
    val imageId: ImageId,
    val text: String,
    val linkUrl: String,
    val startAt: Instant,
    val endAt: Instant,
    val displayOrder: Int,
)
