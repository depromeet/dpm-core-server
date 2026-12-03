package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.application.exception.RollingPaperNotImplementedException
import core.application.rollingPaper.application.service.RollingPaperQueryService
import core.application.rollingPaper.presentation.response.MemberRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.application.rollingPaper.presentation.response.RollingPaperSummaryResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * 롤링페이퍼 조회 API. 이벤트 기간·상태(getEvent)는 구현 완료. 나머지는 아직 명세 스텁이라 501(ROLLING_PAPER-501-01)을 던진다.
 * 각 기능 구현 PR에서 해당 메서드의 던짐을 실제 서비스 호출로 바꾸고 계약 테스트의 501을 제거한다.
 */
@RestController
class RollingPaperQueryController(
    private val rollingPaperQueryService: RollingPaperQueryService,
) : RollingPaperQueryApi {
    // 이벤트 기간·상태는 외부인 비로그인 홈(이벤트 메인)이 토큰 없이 쓴다 → permitAll(@PreAuthorize 없음, 회원 정보 없음).
    @GetMapping("/v3/rolling-papers/event")
    override fun getEvent(): CustomResponse<RollingPaperEventResponse> =
        CustomResponse.ok(rollingPaperQueryService.getEvent())

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/rolling-papers/me/summary")
    override fun getMySummary(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<RollingPaperSummaryResponse> = throw RollingPaperNotImplementedException()

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/rolling-papers/recipients")
    override fun getRecipients(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<RollingPaperRecipientsResponse> =
        CustomResponse.ok(
            rollingPaperQueryService.getRecipients(memberId),
        )

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/members/{memberId}/rolling-papers")
    override fun getMemberRollingPapers(
        @PathVariable(name = "memberId") targetMemberId: MemberId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MemberRollingPapersResponse> = throw RollingPaperNotImplementedException()

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/rolling-papers/me/received")
    override fun getMyReceived(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MyReceivedRollingPapersResponse> = throw RollingPaperNotImplementedException()

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v3/rolling-papers/me/sent")
    override fun getMySent(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MySentRollingPapersResponse> = throw RollingPaperNotImplementedException()
}
