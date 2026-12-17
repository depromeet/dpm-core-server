package core.application.attendance.application.service

import core.domain.attendance.enums.AttendanceGraduationStatus
import core.domain.attendance.port.outbound.query.AttendanceSummaryQueryModel
import org.springframework.stereotype.Component

/**
 * 수료 판정. 조회마다 계산하며 저장하지 않는다.
 * 온라인·오프라인을 나누지 않고 합산한 환산 결석이 3회 이상이면 AT_RISK, 4회 이상이면 IMPOSSIBLE 이다.
 * 0.5회 단위를 버림 없이 다루려고 2배 정수(halfUnits)로 센다:
 * ABSENT 2, LATE_AND_EARLY_LEAVE 2, LATE 1, EARLY_LEAVE 1, 인정 결석/미인증 0.
 */
@Component
class AttendanceGraduationEvaluator {
    fun evaluate(summary: AttendanceSummaryQueryModel): AttendanceGraduationStatus {
        val absenceHalfUnits = absenceHalfUnits(summary)

        return when {
            absenceHalfUnits >= IMPOSSIBLE_ABSENCE_HALF_UNITS -> AttendanceGraduationStatus.IMPOSSIBLE
            absenceHalfUnits >= AT_RISK_ABSENCE_HALF_UNITS -> AttendanceGraduationStatus.AT_RISK
            else -> AttendanceGraduationStatus.NORMAL
        }
    }

    companion object {
        /** 환산 결석 4회 이상이면 수료 불가 */
        const val IMPOSSIBLE_ABSENCE_HALF_UNITS = 8

        /** 환산 결석 3회 이상이면 수료 위험 */
        const val AT_RISK_ABSENCE_HALF_UNITS = 6

        fun absenceHalfUnits(summary: AttendanceSummaryQueryModel): Long =
            (summary.absentCount.toLong() + summary.lateAndEarlyLeaveCount) * 2 +
                summary.lateCount +
                summary.earlyLeaveCount
    }
}
