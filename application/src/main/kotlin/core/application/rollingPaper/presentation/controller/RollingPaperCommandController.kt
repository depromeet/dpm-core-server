package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.application.exception.RollingPaperNotImplementedException
import core.application.rollingPaper.application.service.RollingPaperCommandService
import core.application.rollingPaper.presentation.request.RollingPaperReportRequest
import core.application.rollingPaper.presentation.request.RollingPaperWriteRequest
import core.application.rollingPaper.presentation.response.RollingPaperWriteResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 롤링페이퍼 작성·읽음·신고 API.
 * 작성(write)은 구현 완료. 읽음·신고는 아직 명세 스텁이라 501(ROLLING_PAPER-501-01)을 던진다.
 */
@RestController
class RollingPaperCommandController(
    private val rollingPaperCommandService: RollingPaperCommandService,
) : RollingPaperCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v3/rolling-papers")
    override fun write(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse> {
        val rollingPaperId =
            rollingPaperCommandService.write(
                senderId = memberId,
                receiverId = MemberId(request.receiverId),
                stationery = request.stationery,
                visibility = request.visibility,
                content = request.content,
                requestKey = request.requestKey,
            )
        return CustomResponse.created(RollingPaperWriteResponse(rollingPaperId))
    }

    @PreAuthorize("hasAuthority('read:member')")
    @PatchMapping("/v3/rolling-papers/me/received/read")
    override fun readAllReceived(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<Void> = throw RollingPaperNotImplementedException()

    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v3/rolling-papers/{rollingPaperId}/reports")
    override fun report(
        @PathVariable(name = "rollingPaperId") rollingPaperId: RollingPaperId,
        @CurrentMemberId memberId: MemberId,
        @RequestBody request: RollingPaperReportRequest,
    ): CustomResponse<Void> = throw RollingPaperNotImplementedException()
}
