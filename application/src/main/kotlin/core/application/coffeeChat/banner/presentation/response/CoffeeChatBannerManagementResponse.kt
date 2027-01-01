package core.application.coffeeChat.banner.presentation.response

import core.application.common.converter.TimeMapper.instantToLocalDateTime
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "운영진 관리용 커피챗 배너 하나")
data class CoffeeChatBannerManagementResponse(
    @field:Schema(description = "배너 ID", example = "3")
    val bannerId: Long,
    @field:Schema(description = "배너가 속한 기수 ID", example = "19")
    val cohortId: Long,
    @field:Schema(description = "배너 이미지 ID. 이미지는 이미지 조회 API 로 읽는다", example = "12")
    val imageId: Long,
    @field:Schema(description = "배너 문구", example = "커피챗 후기 남기고 선물 받기")
    val text: String,
    @field:Schema(description = "배너를 눌렀을 때 이동할 https 주소", example = "https://example.com/events/coffee-chat")
    val linkUrl: String,
    @field:Schema(description = "노출 시작 시각(KST). 이 시각부터 노출한다", example = "2026-12-29T00:00:00")
    val startAt: LocalDateTime,
    @field:Schema(description = "노출 종료 시각(KST). 이 시각부터 노출하지 않는다", example = "2027-01-05T00:00:00")
    val endAt: LocalDateTime,
    @field:Schema(description = "표시 순서. 작을수록 먼저 노출한다", example = "0")
    val displayOrder: Int,
    @field:Schema(description = "등록 시각(KST)", example = "2026-12-28T15:30:00")
    val createdAt: LocalDateTime,
    @field:Schema(description = "마지막 수정 시각(KST)", example = "2026-12-28T15:30:00")
    val updatedAt: LocalDateTime,
) {
    companion object {
        fun from(banner: CoffeeChatBanner): CoffeeChatBannerManagementResponse =
            CoffeeChatBannerManagementResponse(
                bannerId = requireNotNull(banner.id).value,
                cohortId = banner.cohortId.value,
                imageId = banner.imageId.value,
                text = banner.text,
                linkUrl = banner.linkUrl,
                startAt = instantToLocalDateTime(banner.startAt),
                endAt = instantToLocalDateTime(banner.endAt),
                displayOrder = banner.displayOrder,
                createdAt = instantToLocalDateTime(banner.createdAt),
                updatedAt = instantToLocalDateTime(banner.updatedAt),
            )
    }
}
