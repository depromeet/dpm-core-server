package core.application.memberProfile.presentation.response

import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "소셜뱃지 목록. 정렬은 SocialBadgeType enum 선언 순서(GITHUB → LINKEDIN → BEHANCE → BLOG → NOTION)")
data class SocialBadgesResponse(
    @field:Schema(description = "소셜뱃지 리스트")
    val badges: List<SocialBadgeResponse>,
) {
    companion object {
        fun from(badges: List<SocialBadge>): SocialBadgesResponse =
            SocialBadgesResponse(
                badges = badges.sortedBy { it.type.ordinal }.map(SocialBadgeResponse::from),
            )
    }
}
