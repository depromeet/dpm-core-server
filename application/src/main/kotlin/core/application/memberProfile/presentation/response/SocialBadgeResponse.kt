package core.application.memberProfile.presentation.response

import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "소셜뱃지 하나")
data class SocialBadgeResponse(
    @field:Schema(description = "소셜 링크 종류", example = "GITHUB")
    val type: SocialBadgeType,
    @field:Schema(description = "링크 URL", example = "https://github.com/octocat")
    val url: String,
) {
    companion object {
        fun from(badge: SocialBadge): SocialBadgeResponse =
            SocialBadgeResponse(
                type = badge.type,
                url = badge.url,
            )
    }
}
