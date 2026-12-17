package core.application.attendance

import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant

class AttendanceEarlyLeaveStatusTest {
    private val attendedAt = Instant.parse("2026-11-07T05:10:00Z")
    private val changedAt = Instant.parse("2026-11-07T09:00:00Z")

    @ParameterizedTest(name = "{0} → {1}: 기존 기록 사라짐 {2}")
    @CsvSource(
        "LATE, EARLY_LEAVE, true",
        "LATE_AND_EARLY_LEAVE, EARLY_LEAVE, true",
        "EARLY_LEAVE, LATE, true",
        "LATE_AND_EARLY_LEAVE, LATE, true",
        "LATE, LATE_AND_EARLY_LEAVE, false",
        "EARLY_LEAVE, LATE_AND_EARLY_LEAVE, false",
        "PRESENT, EARLY_LEAVE, false",
        "ABSENT, EARLY_LEAVE, false",
        "LATE, LATE, false",
        "EARLY_LEAVE, EARLY_LEAVE, false",
        "LATE, PRESENT, false",
        "EARLY_LEAVE, ABSENT, false",
    )
    fun `지각에 조퇴만, 조퇴에 지각만 덮어쓰는 변경만 기존 기록을 지운다`(
        current: AttendanceStatus,
        target: AttendanceStatus,
        drops: Boolean,
    ) {
        assertThat(current.dropsLateOrEarlyLeaveBy(target)).isEqualTo(drops)
    }

    @Test
    fun `조퇴가 포함된 상태는 참여로 보아 세션 피드백 대상이고 인증 시각을 남긴다`() {
        AttendanceStatus.EARLY_LEAVE_STATUSES.forEach { status ->
            val attendance = attended(AttendanceStatus.LATE)
            attendance.updateStatus(status, changedAt)
            assertThat(attendance.attendedAt).isEqualTo(attendedAt)
            assertThat(attendance.isSessionFeedbackEligible()).isTrue()
        }
        val corrected = attended(AttendanceStatus.LATE_AND_EARLY_LEAVE)
        corrected.updateStatus(AttendanceStatus.LATE, changedAt)
        assertThat(corrected.attendedAt).isNull()
    }

    @Test
    fun `운영진이 기록한 조퇴는 출석 정책 재계산 대상이 아니다`() {
        val attendance = attended(AttendanceStatus.LATE)
        attendance.updateStatus(AttendanceStatus.EARLY_LEAVE, changedAt)

        assertThat(attendance.recalculateStatusByPolicy(attendedAt.plusSeconds(3600), attendedAt.plusSeconds(7200), changedAt)).isNull()
        assertThat(attendance.canRecordAttendance()).isFalse()
        assertThat(attendance.isAutoAbsenceTarget()).isFalse()
    }

    private fun attended(status: AttendanceStatus) =
        Attendance(
            sessionId = SessionId(1),
            memberId = MemberId(1),
            status = status,
            attendedAt = attendedAt,
        )
}
