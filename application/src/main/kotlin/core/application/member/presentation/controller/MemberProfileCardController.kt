package core.application.member.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.member.presentation.response.MemberProfileCardResponse
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class MemberProfileCardController(
    private val memberProfileCardQueryService: MemberProfileCardQueryService,
) : MemberProfileCardApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/members/{memberId}/profile")
    override fun getProfile(
        @PathVariable(name = "memberId") memberId: MemberId,
    ): CustomResponse<MemberProfileCardResponse> = CustomResponse.ok(memberProfileCardQueryService.getProfile(memberId))
}
