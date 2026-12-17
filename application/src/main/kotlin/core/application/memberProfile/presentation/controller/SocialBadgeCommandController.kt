package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.application.memberProfile.application.service.SocialBadgeCommandService
import core.application.memberProfile.presentation.request.SocialBadgesReplaceRequest
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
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

    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/v1/members/me/profile/social-badges/{type}")
    override fun deleteMyBadgeByType(
        @CurrentMemberId memberId: MemberId,
        @PathVariable type: SocialBadgeType,
    ): CustomResponse<Nothing> {
        socialBadgeCommandService.deleteByType(memberId, type)
        return CustomResponse.noContent()
    }
}
