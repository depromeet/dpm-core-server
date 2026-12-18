package core.application.memberProfile.presentation.response

import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description =
        "링크 목록. 정렬은 SocialBadgeType enum 선언 순서" +
            "(GITHUB → LINKEDIN → BEHANCE → INSTAGRAM → NOTION → GENERAL). " +
            "GENERAL 은 일반 링크로 멤버당 여러 개가 반환될 수 있다.",
)
data class SocialBadgesResponse(
    @field:Schema(description = "링크 리스트")
    val badges: List<SocialBadgeResponse>,
) {
    companion object {
        fun from(badges: List<SocialBadge>): SocialBadgesResponse =
            SocialBadgesResponse(
                badges = badges.sortedBy { it.type.ordinal }.map(SocialBadgeResponse::from),
            )
    }
}
