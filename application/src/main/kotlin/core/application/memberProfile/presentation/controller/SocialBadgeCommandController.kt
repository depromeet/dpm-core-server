package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.application.service.SocialBadgeCommandService
import core.application.memberProfile.presentation.request.SocialBadgesReplaceRequest
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class SocialBadgeCommandController(
    private val socialBadgeCommandService: SocialBadgeCommandService,
) : SocialBadgeCommandApi {
    @PreAuthorize("isAuthenticated()")
    @PutMapping("/v1/members/me/profile/social-badges")
    override fun replaceMyBadges(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: SocialBadgesReplaceRequest,
    ): CustomResponse<SocialBadgesResponse> =
        CustomResponse.ok(
            socialBadgeCommandService.replaceAll(memberId, request.badges.orEmpty()),
        )
}
