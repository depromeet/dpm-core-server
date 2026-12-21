package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.application.service.RollingPaperGiftService
import core.application.rollingPaper.application.service.RollingPaperQueryService
import core.application.rollingPaper.presentation.annotation.CurrentRollingPaperPrincipal
import core.application.rollingPaper.presentation.annotation.CurrentRollingPaperPrincipalOrNull
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersV2Response
import core.application.rollingPaper.presentation.response.MyRollingPaperResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersV2Response
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperGiftPreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperInvitePreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperPageResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * 롤링페이퍼 조회 API. 이벤트·받는 사람 목록·내 요약·받은/보낸 목록·친구 페이지·초대장 조회.
 */
@RestController
class RollingPaperQueryController(
    private val rollingPaperQueryService: RollingPaperQueryService,
    private val rollingPaperGiftService: RollingPaperGiftService,
) : RollingPaperQueryApi {
    // 이벤트 기간·상태는 외부인 비로그인 홈(이벤트 메인)이 토큰 없이 쓴다 → permitAll(@PreAuthorize 없음, 회원 정보 없음).
    @GetMapping("/v1/rolling-papers/event")
    override fun getEvent(): CustomResponse<RollingPaperEventResponse> =
        CustomResponse.ok(rollingPaperQueryService.getEvent())

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/rolling-papers/me")
    override fun getMyRollingPaper(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<MyRollingPaperResponse> = CustomResponse.ok(rollingPaperQueryService.getMyRollingPaper(principal))

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/rolling-papers/me/received")
    override fun getMyReceived(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<MyReceivedRollingPapersResponse> =
        CustomResponse.ok(
            rollingPaperQueryService.getMyReceived(principal),
        )

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/rolling-papers/me/sent")
    override fun getMySent(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<MySentRollingPapersResponse> = CustomResponse.ok(rollingPaperQueryService.getMySent(principal))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/rolling-papers/recipients")
    override fun getRecipients(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<RollingPaperRecipientsResponse> =
        CustomResponse.ok(
            rollingPaperQueryService.getRecipients(memberId),
        )

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/{memberId}/rolling-papers")
    override fun getMemberRollingPapers(
        @PathVariable(name = "memberId") targetMemberId: MemberId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<RollingPaperPageResponse> =
        CustomResponse.ok(rollingPaperQueryService.getMemberRollingPapers(targetMemberId, memberId))

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/rolling-papers/invites/{slug}/rolling-papers")
    override fun getRollingPapersByInvite(
        @PathVariable(name = "slug") slug: String,
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<RollingPaperPageResponse> =
        CustomResponse.ok(rollingPaperQueryService.getRollingPapersByInvite(slug, principal))

    // 초대장 첫 화면은 비로그인으로도 열린다 → @PreAuthorize 없음. 로그인했으면 isMine 계산용으로만 식별자를 읽는다.
    @GetMapping("/v1/rolling-papers/invites/{slug}")
    override fun getInvitePreview(
        @PathVariable(name = "slug") slug: String,
        @CurrentRollingPaperPrincipalOrNull principal: RollingPaperPrincipal?,
    ): CustomResponse<RollingPaperInvitePreviewResponse> =
        CustomResponse.ok(rollingPaperQueryService.getInvitePreview(slug, principal))

    // 미리보기는 비로그인으로도 열린다 → @PreAuthorize 없음. 로그인 토큰이 유효하지 않으면 JWT 필터가 401.
    @GetMapping("/v1/rolling-papers/gifts/{token}")
    override fun getGiftPreview(
        @PathVariable(name = "token") token: String,
        @CurrentRollingPaperPrincipalOrNull principal: RollingPaperPrincipal?,
    ): CustomResponse<RollingPaperGiftPreviewResponse> =
        CustomResponse.ok(
            rollingPaperGiftService.preview(principal, token),
        )

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v2/rolling-papers/me/sent")
    override fun getMySentV2(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<MySentRollingPapersV2Response> =
        CustomResponse.ok(
            rollingPaperQueryService.getMySentV2(principal),
        )

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v2/rolling-papers/me/received")
    override fun getMyReceivedV2(
        @CurrentRollingPaperPrincipal principal: RollingPaperPrincipal,
    ): CustomResponse<MyReceivedRollingPapersV2Response> =
        CustomResponse.ok(rollingPaperQueryService.getMyReceivedV2(principal))
}
