package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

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
    ): CustomResponse<BusinessCardResponse> =
        CustomResponse.ok(businessCardQueryService.getBusinessCard(viewerId = memberId, targetId = memberId))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/{memberId}/profile/business-card")
    override fun getBusinessCard(
        @CurrentMemberId viewerId: MemberId,
        @PathVariable(name = "memberId") memberId: MemberId,
    ): CustomResponse<BusinessCardResponse> =
        CustomResponse.ok(businessCardQueryService.getBusinessCard(viewerId = viewerId, targetId = memberId))

    /** 경로의 memberId 가 숫자가 아니거나 Long 범위를 벗어나면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
