package core.application.attendance.presentation.controller

import core.application.attendance.application.service.AbsenceReasonCommandService
import core.application.attendance.application.service.AttendanceCommandService
import core.application.attendance.presentation.mapper.AttendanceMapper.toAttendanceResponse
import core.application.attendance.presentation.mapper.AttendanceMapper.toAttendanceStatusUpdateCommand
import core.application.attendance.presentation.request.AbsenceReasonReviewRequest
import core.application.attendance.presentation.request.AbsenceReasonReviewV3Request
import core.application.attendance.presentation.request.AbsenceReportCreateRequest
import core.application.attendance.presentation.request.AbsenceReportUpdateRequest
import core.application.attendance.presentation.request.AttendanceRecordRequest
import core.application.attendance.presentation.request.AttendanceStatusBulkUpdateRequest
import core.application.attendance.presentation.request.AttendanceStatusBulkUpdateV2Request
import core.application.attendance.presentation.request.AttendanceStatusUpdateRequest
import core.application.attendance.presentation.request.AttendanceStatusUpdateV2Request
import core.application.attendance.presentation.response.AbsenceReasonReviewResponse
import core.application.attendance.presentation.response.AttendanceResponse
import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.absencereason.port.inbound.command.AbsenceReasonReviewCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportCreateCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportUpdateCommand
import core.domain.attendance.port.inbound.command.AttendanceRecordCommand
import core.domain.attendance.port.inbound.command.AttendanceStatusUpdateCommand
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant

@RestController
class AttendanceCommandController(
    private val attendanceCommandService: AttendanceCommandService,
    private val absenceReasonCommandService: AbsenceReasonCommandService,
    private val clock: Clock,
) : AttendanceCommandApi {
    @PreAuthorize("hasAuthority('create:attendance')")
    @PostMapping("/v1/sessions/{sessionId}/attendances")
    override fun createAttendance(
        @PathVariable sessionId: SessionId,
        @CurrentMemberId memberId: MemberId,
        @RequestBody request: AttendanceRecordRequest,
    ): CustomResponse<AttendanceResponse> {
        // 출석 구간은 요청을 받은 시각으로 판정한다.
        val attendedAt = Instant.now(clock)
        val recorded =
            attendanceCommandService.attendSession(
                AttendanceRecordCommand(
                    sessionId = sessionId,
                    memberId = memberId,
                    attendedAt = attendedAt,
                    attendanceCode = request.attendanceCode,
                ),
            )

        return CustomResponse.ok(toAttendanceResponse(recorded.status, recorded.attendedAt))
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v1/sessions/{sessionId}/attendances/{memberId}")
    override fun updateAttendance(
        @PathVariable sessionId: SessionId,
        @PathVariable memberId: MemberId,
        @RequestBody request: AttendanceStatusUpdateRequest,
    ): CustomResponse<Void> {
        attendanceCommandService.updateAttendanceStatus(
            toAttendanceStatusUpdateCommand(sessionId, memberId, request),
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v1/sessions/{sessionId}/attendances/bulk")
    override fun updateAttendanceBulk(
        @PathVariable sessionId: SessionId,
        @Valid @RequestBody request: AttendanceStatusBulkUpdateRequest,
    ): CustomResponse<Void> {
        attendanceCommandService.updateAttendanceStatusBulk(
            sessionId,
            request.attendanceStatus,
            request.toMemberIds(),
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v2/sessions/{sessionId}/attendances/{memberId}")
    override fun updateAttendanceV2(
        @PathVariable sessionId: SessionId,
        @PathVariable memberId: MemberId,
        @RequestBody request: AttendanceStatusUpdateV2Request,
    ): CustomResponse<Void> {
        attendanceCommandService.updateAttendanceStatus(
            AttendanceStatusUpdateCommand(sessionId, memberId, request.attendanceStatus, request.correction),
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v2/sessions/{sessionId}/attendances/bulk")
    override fun updateAttendanceBulkV2(
        @PathVariable sessionId: SessionId,
        @Valid @RequestBody request: AttendanceStatusBulkUpdateV2Request,
    ): CustomResponse<Void> {
        attendanceCommandService.updateAttendanceStatusBulk(
            sessionId,
            request.attendanceStatus,
            request.toMemberIds(),
            request.correction,
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('create:attendance')")
    @PostMapping("/v3/sessions/{sessionId}/absence-reasons")
    override fun createAbsenceReport(
        @PathVariable sessionId: SessionId,
        @CurrentMemberId memberId: MemberId,
        @RequestBody request: AbsenceReportCreateRequest,
    ): CustomResponse<Void> {
        absenceReasonCommandService.submitAbsenceReason(
            AbsenceReportCreateCommand(
                sessionId = sessionId,
                memberId = memberId,
                contents = request.contents,
                imageIds = request.toImageIds(),
            ),
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('create:attendance')")
    @PatchMapping("/v3/sessions/{sessionId}/absence-reasons")
    override fun updateAbsenceReport(
        @PathVariable sessionId: SessionId,
        @CurrentMemberId memberId: MemberId,
        @RequestBody request: AbsenceReportUpdateRequest,
    ): CustomResponse<Void> {
        absenceReasonCommandService.updateAbsenceReason(
            AbsenceReportUpdateCommand(
                sessionId = sessionId,
                memberId = memberId,
                contents = request.contents,
                imageIds = request.toImageIds(),
            ),
        )

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('create:attendance')")
    @DeleteMapping("/v2/sessions/{sessionId}/absence-reasons")
    override fun deleteAbsenceReport(
        @PathVariable sessionId: SessionId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<Void> {
        absenceReasonCommandService.deleteAbsenceReason(sessionId, memberId)

        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v2/sessions/{sessionId}/absence-reasons/{memberId}/review")
    override fun reviewAbsenceReport(
        @PathVariable sessionId: SessionId,
        @PathVariable memberId: MemberId,
        @RequestBody request: AbsenceReasonReviewRequest,
    ): CustomResponse<Void> {
        absenceReasonCommandService.reviewAbsenceReason(
            AbsenceReasonReviewCommand(
                sessionId = sessionId,
                memberId = memberId,
                approved = request.approved,
                expectedReviewVersion = request.expectedReviewVersion,
                finalAttendanceStatus = request.finalAttendanceStatus,
                allowReReview = false,
            ),
        )
        return CustomResponse.ok()
    }

    @PreAuthorize("hasAuthority('update:attendance')")
    @PatchMapping("/v3/sessions/{sessionId}/absence-reasons/{memberId}/review")
    override fun reviewAbsenceReportV3(
        @PathVariable sessionId: SessionId,
        @PathVariable memberId: MemberId,
        @RequestBody request: AbsenceReasonReviewV3Request,
    ): CustomResponse<AbsenceReasonReviewResponse> {
        val result =
            absenceReasonCommandService.reviewAbsenceReason(
                AbsenceReasonReviewCommand(
                    sessionId = sessionId,
                    memberId = memberId,
                    approved = request.approved,
                    expectedReviewVersion = request.expectedReviewVersion,
                    finalAttendanceStatus = request.finalAttendanceStatus,
                    reasonType = request.reasonType,
                    expectedAttendanceStatus = request.expectedAttendanceStatus,
                ),
            )

        return CustomResponse.ok(result)
    }
}
