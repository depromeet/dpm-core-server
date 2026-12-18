package core.application.memberProfile.presentation.response

import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description =
        "링크 목록. 유저가 PUT 으로 저장한 리스트 순서대로 반환된다. " +
            "GENERAL 은 일반 링크로 멤버당 여러 개가 반환될 수 있다.",
)
data class SocialBadgesResponse(
    @field:Schema(description = "링크 리스트")
    val badges: List<SocialBadgeResponse>,
) {
    companion object {
        fun from(badges: List<SocialBadge>): SocialBadgesResponse =
            SocialBadgesResponse(
                badges = badges.map(SocialBadgeResponse::from),
            )
    }
}
