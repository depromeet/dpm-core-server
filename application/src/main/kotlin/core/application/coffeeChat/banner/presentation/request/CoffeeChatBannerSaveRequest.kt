package core.application.coffeeChat.banner.presentation.request

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.common.converter.TimeMapper.localDateTimeToInstant
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.domain.image.vo.ImageId
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull
import java.time.LocalDateTime

@Schema(description = "커피챗 홈 배너 등록·수정 요청. 수정은 모든 값을 요청 내용으로 바꾼다")
data class CoffeeChatBannerSaveRequest(
    @field:NotNull(message = "imageId 는 필수입니다")
    @field:Schema(
        description = "배너 이미지 ID. 이미지 업로드 API 로 본인이 올린 이미지여야 한다",
        example = "12",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val imageId: Long?,
    @field:NotNull(message = "text 는 필수입니다")
    @field:Schema(
        description = "배너 문구. 공백만 있거나 255자를 넘으면 안 된다",
        example = "커피챗 후기 남기고 선물 받기",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val text: String?,
    @field:NotNull(message = "linkUrl 은 필수입니다")
    @field:Schema(
        description = "배너를 눌렀을 때 이동할 주소. 2048자 이하의 https 주소만 받는다. 포트는 생략하거나 1~65535 여야 한다",
        example = "https://example.com/events/coffee-chat",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val linkUrl: String?,
    @field:NotNull(message = "startAt 은 필수입니다")
    @field:Schema(
        description =
            "노출 시작 시각(KST). 이 시각부터 노출한다. " +
                "기술적 한도로 UTC 기준 1900-01-01 00:00 보다 이르면 받지 않는다",
        example = "2026-12-29T00:00:00",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val startAt: LocalDateTime?,
    @field:NotNull(message = "endAt 은 필수입니다")
    @field:Schema(
        description =
            "노출 종료 시각(KST). 이 시각부터 노출하지 않으며 startAt 보다 늦어야 한다. " +
                "기술적 한도로 UTC 기준 9999-12-31 00:00 보다 늦으면 받지 않는다",
        example = "2027-01-05T00:00:00",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val endAt: LocalDateTime?,
    @field:Schema(
        description = "표시 순서. 작을수록 먼저 노출하며 음수도 받는다. 생략하면 0, 값이 같으면 먼저 등록한 배너가 앞선다",
        example = "0",
        nullable = true,
    )
    val displayOrder: Int? = null,
) {
    fun toCommand(): CoffeeChatBannerSaveCommand =
        CoffeeChatBannerSaveCommand(
            imageId = ImageId(imageId ?: throw invalidInput()),
            text = text ?: throw invalidInput(),
            linkUrl = linkUrl ?: throw invalidInput(),
            startAt = localDateTimeToInstant(startAt ?: throw invalidInput()),
            endAt = localDateTimeToInstant(endAt ?: throw invalidInput()),
            displayOrder = displayOrder ?: DEFAULT_DISPLAY_ORDER,
        )

    private fun invalidInput() = BusinessException(GlobalExceptionCode.INVALID_INPUT)

    companion object {
        const val DEFAULT_DISPLAY_ORDER = 0
    }
}
