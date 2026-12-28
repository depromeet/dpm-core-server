package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class BusinessCardQueryController(
    private val businessCardQueryService: BusinessCardQueryService,
) : BusinessCardQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/me/profile/business-card")
    override fun getMyBusinessCard(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MyBusinessCardResponse> = CustomResponse.ok(businessCardQueryService.getMyBusinessCard(memberId))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/me/profile/business-card/preview")
    override fun getMyBusinessCardPreview(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<BusinessCardResponse> = CustomResponse.ok(businessCardQueryService.getBusinessCard(memberId))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/{memberId}/profile/business-card")
    override fun getBusinessCard(
        @PathVariable(name = "memberId") memberId: MemberId,
    ): CustomResponse<BusinessCardResponse> = CustomResponse.ok(businessCardQueryService.getBusinessCard(memberId))
}
