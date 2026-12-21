package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.application.service.RollingPaperCommandService
import core.application.rollingPaper.application.service.RollingPaperGiftService
import core.application.rollingPaper.application.service.RollingPaperInviteService
import core.application.rollingPaper.application.service.RollingPaperReportService
import core.application.rollingPaper.application.service.RollingPaperSessionService
import core.application.rollingPaper.presentation.annotation.CurrentRollingPaperPrincipal
import core.application.rollingPaper.presentation.request.RollingPaperGiftCreateRequest
import core.application.rollingPaper.presentation.request.RollingPaperReportRequest
import core.application.rollingPaper.presentation.request.RollingPaperWriteRequest
import core.application.rollingPaper.presentation.response.RollingPaperGiftResponse
import core.application.rollingPaper.presentation.response.RollingPaperInviteResponse
import core.application.rollingPaper.presentation.response.RollingPaperWriteResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 롤링페이퍼 작성·초대링크·읽음·신고·탈퇴 API.
 * 작성은 받는 사람 지정 방식에 따라 주소가 셋으로 나뉘고(서비스 로직은 공유), 읽음·신고는 참여자 기준으로 처리한다.
 */
@RestController
class RollingPaperCommandController(
    private val rollingPaperCommandService: RollingPaperCommandService,
    private val rollingPaperInviteService: RollingPaperInviteService,
    private val rollingPaperReportService: RollingPaperReportService,
    private val rollingPaperSessionService: RollingPaperSessionService,
    private val rollingPaperGiftService: RollingPaperGiftService,
) : RollingPaperCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/members/{memberId}/rolling-papers")
    override fun writeToMember(
        @PathVariable(name = "memberId") targetMemberId: MemberId,
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse> {
        val rollingPaperId =
            rollingPaperCommandService.writeToMember(
                senderMemberId = memberId,
                targetMemberId = targetMemberId,
                stationery = request.stationery,
                visibility = request.visibility,
                content = request.content,
                requestKey = request.requestKey,
            )
        return CustomResponse.created(RollingPaperWriteResponse(rollingPaperId))
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/invites/{slug}/rolling-papers")
    override fun writeViaInvite(
        @PathVariable(name = "slug") slug: String,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
        @Valid @RequestBody request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse> {
        val rollingPaperId =
            rollingPaperCommandService.writeViaInvite(
                senderPrincipal = principal,
                inviteSlug = slug,
                stationery = request.stationery,
                visibility = request.visibility,
                content = request.content,
                requestKey = request.requestKey,
            )
        return CustomResponse.created(RollingPaperWriteResponse(rollingPaperId))
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/{rollingPaperId}/replies")
    override fun writeReply(
        @PathVariable(name = "rollingPaperId") rollingPaperId: RollingPaperId,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
        @Valid @RequestBody request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse> {
        val createdId =
            rollingPaperCommandService.writeReply(
                senderPrincipal = principal,
                rollingPaperId = rollingPaperId.value,
                stationery = request.stationery,
                visibility = request.visibility,
                content = request.content,
                requestKey = request.requestKey,
            )
        return CustomResponse.created(RollingPaperWriteResponse(createdId))
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/me/invite")
    override fun createMyInvite(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<RollingPaperInviteResponse> =
        CustomResponse.created(RollingPaperInviteResponse(rollingPaperInviteService.createMyInvite(principal)))

    @PreAuthorize("isAuthenticated()")
    @PatchMapping("/v1/rolling-papers/{rollingPaperId}/read")
    override fun markRead(
        @PathVariable(name = "rollingPaperId") rollingPaperId: RollingPaperId,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<Void> {
        rollingPaperCommandService.markRead(principal, rollingPaperId.value)
        return CustomResponse.noContent()
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/{rollingPaperId}/reports")
    override fun report(
        @PathVariable(name = "rollingPaperId") rollingPaperId: RollingPaperId,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
        @RequestBody request: RollingPaperReportRequest,
    ): CustomResponse<Void> {
        rollingPaperReportService.report(principal, rollingPaperId.value, request.reason, request.detail)
        return CustomResponse.noContent()
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/gifts")
    override fun createGift(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
        @Valid @RequestBody request: RollingPaperGiftCreateRequest,
    ): CustomResponse<RollingPaperGiftResponse> =
        CustomResponse.created(
            rollingPaperGiftService.create(
                principal = principal,
                recipientName = request.recipientName,
                content = request.content,
                stationery = request.stationery,
                visibility = request.visibility,
                requestKey = request.requestKey,
            ),
        )

    @PreAuthorize("isAuthenticated()")
    @PatchMapping("/v1/rolling-papers/gifts/{token}/confirm")
    override fun confirmGift(
        @PathVariable(name = "token") token: String,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<Void> {
        rollingPaperGiftService.confirm(principal, token)
        return CustomResponse.noContent()
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/v1/rolling-papers/gifts/{token}/claim")
    override fun claimGift(
        @PathVariable(name = "token") token: String,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<RollingPaperWriteResponse> =
        CustomResponse.created(RollingPaperWriteResponse(rollingPaperGiftService.claim(principal, token)))

    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/v1/rolling-papers/me/sent/pending/{giftId}")
    override fun hidePendingGift(
        @PathVariable(name = "giftId") giftId: Long,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<Void> {
        rollingPaperGiftService.hidePending(principal, giftId)
        return CustomResponse.noContent()
    }

    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/v1/rolling-papers/me")
    override fun withdrawExternalMember(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): CustomResponse<Void> {
        rollingPaperCommandService.withdrawExternalMember(principal)
        rollingPaperSessionService.clearWithdrawnCookies(principal, request, response)
        return CustomResponse.noContent()
    }
}
