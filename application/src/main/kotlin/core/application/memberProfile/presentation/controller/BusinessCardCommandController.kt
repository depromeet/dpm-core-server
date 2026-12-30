package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class BusinessCardCommandController(
    private val businessCardCommandService: BusinessCardCommandService,
) : BusinessCardCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PutMapping("/v1/members/me/profile/business-card")
    override fun saveMyBusinessCard(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: BusinessCardSaveRequest,
    ): CustomResponse<MyBusinessCardResponse> =
        CustomResponse.ok(businessCardCommandService.saveMyBusinessCard(memberId, request))
}
