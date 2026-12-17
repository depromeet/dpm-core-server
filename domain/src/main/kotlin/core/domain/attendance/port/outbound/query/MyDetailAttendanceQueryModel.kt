package core.domain.attendance.port.outbound.query

import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.session.aggregate.Session
import java.time.Instant

data class MyDetailAttendanceQueryModel(
    val attendance: Attendance,
    val sessionAbsentStart: Instant,
    val sessionDeleted: Boolean,
    val sessionWeek: Int,
    val sessionEventName: String,
    val sessionDate: Instant,
    val sessionPlace: String,
) {
    /** 운영진이 바꾼 기록은 인증 시각을 주지 않는다. 조퇴가 포함된 상태는 운영진이 인증 시각을 남겨 둔 기록이라 준다. */
    val attendedAt: Instant?
        get() =
            attendance.attendedAt.takeIf {
                attendance.updatedAt == null || attendance.status in AttendanceStatus.EARLY_LEAVE_STATUSES
            }

    fun isLateParticipationAvailableAt(now: Instant): Boolean =
        !sessionDeleted &&
            attendance.canRecordAttendance() &&
            Session.isLateParticipationOpenAt(sessionDate, sessionAbsentStart, now)
}
