package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.application.memberProfile.application.service.SocialBadgeQueryService
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class SocialBadgeQueryController(
    private val socialBadgeQueryService: SocialBadgeQueryService,
) : SocialBadgeQueryApi {
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/members/me/profile/social-badges")
    override fun getMySocialBadges(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<SocialBadgesResponse> = CustomResponse.ok(socialBadgeQueryService.getMySocialBadges(memberId))
}
