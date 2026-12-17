package core.application.session.presentation.mapper

import core.application.common.converter.TimeMapper.instantToLocalDateTime
import core.application.common.converter.TimeMapper.localDateTimeToInstant
import core.application.session.presentation.request.SessionCreateRequest
import core.application.session.presentation.request.SessionUpdateRequest
import core.application.session.presentation.response.AttendanceTimeResponse
import core.application.session.presentation.response.NextSessionResponse
import core.application.session.presentation.response.SessionDetailForDeeperResponse
import core.application.session.presentation.response.SessionDetailResponse
import core.application.session.presentation.response.SessionListDetailResponse
import core.application.session.presentation.response.SessionListResponse
import core.application.session.presentation.response.SessionSelectorItemResponse
import core.application.session.presentation.response.SessionSelectorResponse
import core.application.session.presentation.response.SessionWeekResponse
import core.application.session.presentation.response.SessionWeeksResponse
import core.application.sessionFeedback.presentation.response.SessionFeedbackSettingsResponse
import core.application.sessionFeedback.presentation.response.SessionListFeedbackResponse
import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.session.aggregate.Session
import core.domain.session.port.inbound.command.SessionAttendancePolicyCommand
import core.domain.session.port.inbound.command.SessionCreateCommand
import core.domain.session.port.inbound.command.SessionUpdateCommand
import core.domain.session.port.inbound.query.SessionSelectorQueryModel
import core.domain.session.port.inbound.query.SessionWeekQueryModel
import core.domain.session.vo.AttendancePolicy
import core.domain.session.vo.SessionId
import core.domain.sessionFeedback.aggregate.SessionFeedbackForm
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

object SessionMapper {
    fun toNextSessionResponse(
        session: Session,
        isAdmin: Boolean,
    ): NextSessionResponse =
        with(session) {
            NextSessionResponse(
                id = id?.value ?: throw IllegalStateException("Session ID cannot be null"),
                week = week,
                name = eventName,
                place = place,
                isOnline = isOnline,
                date = instantToLocalDateTime(date),
                attendanceStart = instantToLocalDateTime(attendancePolicy.attendanceStart),
                lateStart = instantToLocalDateTime(attendancePolicy.lateStart),
                absentStart = instantToLocalDateTime(attendancePolicy.absentStart),
                lateParticipationDeadline = instantToLocalDateTime(lateParticipationDeadline()),
                attendanceCode = if (isAdmin) attendancePolicy.attendanceCode else "",
                canRecordAttendance = !isAdmin,
            )
        }

    fun toSessionListResponse(
        sessions: List<Session>,
        feedbackBySessionId: Map<Long, SessionListFeedbackResponse> = emptyMap(),
    ): SessionListResponse =
        sessions.run {
            if (isEmpty()) return SessionListResponse(sessions = emptyList())

            SessionListResponse(
                sessions =
                    map {
                        val sessionId = it.id!!.value
                        SessionListDetailResponse(
                            id = sessionId,
                            week = it.week,
                            name = it.eventName,
                            date = instantToLocalDateTime(it.date),
                            place = it.place,
                            isOnline = it.isOnline,
                            feedback = feedbackBySessionId[sessionId],
                        )
                    },
            )
        }

    fun toSessionDetailResponse(
        session: Session,
        feedbackForm: SessionFeedbackForm?,
        clock: Clock,
    ): SessionDetailResponse =
        with(session) {
            SessionDetailResponse(
                id = id!!.value,
                week = week,
                name = eventName,
                place = place,
                isOnline = isOnline,
                date = instantToLocalDateTime(date),
                attendanceStart =
                    instantToLocalDateTime(session.attendancePolicy.attendanceStart),
                lateStart = instantToLocalDateTime(session.attendancePolicy.lateStart),
                absentStart = instantToLocalDateTime(session.attendancePolicy.absentStart),
                attendanceCode = session.attendancePolicy.attendanceCode,
                feedback = feedbackForm?.let { SessionFeedbackSettingsResponse.of(it, clock) },
            )
        }

    fun toSessionDetailForDeeperResponse(
        session: Session,
        attendance: Attendance,
        now: Instant,
        canRecordAttendance: Boolean = true,
    ): SessionDetailForDeeperResponse =
        with(session) {
            SessionDetailForDeeperResponse.of(
                id = id!!,
                week = week,
                name = eventName,
                place = place,
                isOnline = isOnline,
                date = instantToLocalDateTime(date),
                attendanceStart =
                    instantToLocalDateTime(session.attendancePolicy.attendanceStart),
                lateStart = instantToLocalDateTime(session.attendancePolicy.lateStart),
                absentStart = instantToLocalDateTime(session.attendancePolicy.absentStart),
                attendanceStatus = attendance.status,
                lateParticipationDeadline = instantToLocalDateTime(lateParticipationDeadline()),
                canRegisterLateParticipation =
                    canRecordAttendance && isLateParticipationOpenAt(now) && attendance.canRecordAttendance(),
                // 운영진이 바꾼 기록(updatedAt 있음)은 인증 시각이 남은 예전 기록도 attendedAt 을 null 로 준다(조퇴·지각+조퇴 제외)
                attendedAt =
                    if (attendance.updatedAt != null && attendance.status !in AttendanceStatus.EARLY_LEAVE_STATUSES) {
                        null
                    } else {
                        instantToLocalDateTime(attendance.attendedAt)
                    },
                canRecordAttendance = canRecordAttendance,
            )
        }

    fun toAttendanceTimeResponse(attendancePolicy: AttendancePolicy) =
        AttendanceTimeResponse(
            attendanceStartTime =
                instantToLocalDateTime(attendancePolicy.attendanceStart),
            attendanceLateTime = instantToLocalDateTime(attendancePolicy.lateStart),
            attendanceAbsentTime = instantToLocalDateTime(attendancePolicy.absentStart),
        )

    fun toSessionCreateCommand(request: SessionCreateRequest) =
        SessionCreateCommand(
            eventName = request.name,
            date = localDateTimeToInstant(request.date),
            isOnline = request.isOnline,
            place = request.place,
            week = request.week,
            attendanceStart = localDateTimeToInstant(request.attendanceStart),
            lateStart = localDateTimeToInstant(request.lateStart),
            absentStart = localDateTimeToInstant(request.absentStart),
            feedbackEnabled = request.feedbackEnabled ?: false,
            feedbackStartAt = localDateTimeToInstant(request.feedbackStartAt),
            feedbackPushEnabled = request.feedbackPushEnabled ?: true,
        )

    fun toSessionUpdateCommand(request: SessionUpdateRequest) =
        SessionUpdateCommand(
            sessionId = SessionId(request.sessionId),
            eventName = request.name,
            date = localDateTimeToInstant(request.date),
            isOnline = request.isOnline,
            place = request.place,
            week = request.week,
            attendanceStart = localDateTimeToInstant(request.attendanceStart),
            lateStart = localDateTimeToInstant(request.lateStart),
            absentStart = localDateTimeToInstant(request.absentStart),
            feedbackEnabled = request.feedbackEnabled,
            feedbackStartAt = localDateTimeToInstant(request.feedbackStartAt),
            feedbackPushEnabled = request.feedbackPushEnabled,
        )

    fun toSessionWeeksResponse(model: List<SessionWeekQueryModel>): SessionWeeksResponse {
        if (model.isEmpty()) {
            return SessionWeeksResponse(
                sessions = emptyList(),
            )
        }

        return SessionWeeksResponse(
            sessions =
                model.map {
                    SessionWeekResponse(
                        id = it.sessionId,
                        week = it.week,
                        date = instantToLocalDateTime(it.date),
                    )
                },
        )
    }

    fun toSessionSelectorResponse(
        models: List<SessionSelectorQueryModel>,
        canRecordAttendance: Boolean = true,
    ): SessionSelectorResponse =
        SessionSelectorResponse(
            sessions =
                models.map {
                    SessionSelectorItemResponse(
                        id = it.sessionId,
                        week = it.week,
                        date = instantToLocalDateTime(it.date),
                        eventName = it.eventName,
                        place = it.place,
                        isOnline = it.isOnline,
                        attendanceStatus = it.attendanceStatus,
                        canRecordAttendance = canRecordAttendance,
                    )
                },
        )

    fun toSessionAttendancePolicyChangedCommand(
        sessionId: SessionId,
        attendanceStart: LocalDateTime,
        lateStart: LocalDateTime,
        absentStart: LocalDateTime,
    ) = SessionAttendancePolicyCommand(
        sessionId = sessionId,
        attendanceStart = localDateTimeToInstant(attendanceStart),
        lateStart = localDateTimeToInstant(lateStart),
        absentStart = localDateTimeToInstant(absentStart),
    )
}
