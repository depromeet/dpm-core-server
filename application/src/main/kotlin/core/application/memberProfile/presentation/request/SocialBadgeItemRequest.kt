package core.application.memberProfile.presentation.request

import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "소셜뱃지 하나")
data class SocialBadgeItemRequest(
    @field:NotNull(message = "type 은 필수입니다")
    @field:Schema(description = "소셜 링크 종류", example = "GITHUB")
    val type: SocialBadgeType?,
    @field:NotNull(message = "url 은 필수입니다")
    @field:Schema(description = "링크 URL. 공백·빈 문자열·2048자 초과 금지", example = "https://github.com/octocat")
    val url: String?,
)
