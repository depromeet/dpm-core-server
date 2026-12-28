package core.domain.absencereason.enums

import core.domain.attendance.enums.AttendanceStatus

/**
 * 승인된 사유서가 출석에 반영한 결과. 반려·검토 대기와 규정 도입 전 승인은 null 이다.
 *
 * - [EXCUSED]: 출석 인정(EXCUSED_ABSENT)
 * - [LATE_ALLOWANCE]: 지각 인정 한도를 한 번 사용해 지각(LATE)
 * - [LIMIT_EXCEEDED_ABSENT]: 증빙은 유효하지만 지각 인정 한도를 넘어 결석(ABSENT)
 *
 * [attendanceStatus]는 기록이 없을 때의 결과다. 이미 기록된 조퇴까지 반영한 최종 상태는 [attendanceStatusOver]로 구한다.
 */
enum class AbsenceReasonReviewOutcome(
    val attendanceStatus: AttendanceStatus,
) {
    EXCUSED(AttendanceStatus.EXCUSED_ABSENT),
    LATE_ALLOWANCE(AttendanceStatus.LATE),
    LIMIT_EXCEEDED_ABSENT(AttendanceStatus.ABSENT),
    ;

    /**
     * [current] 기록이 있는 세션을 이 결과로 승인했을 때의 출석. 이미 지각 인정으로 승인된 뒤 더해진 조퇴는 재심사해도 지각+조퇴로 지킨다.
     * 예상 결과 안내·확인·저장이 모두 이 값을 쓴다.
     */
    fun attendanceStatusOver(current: AttendanceStatus?): AttendanceStatus =
        attendanceStatus.keepingEarlyLeaveOf(current)

    companion object {
        /** 승인으로 나올 수 있는 출석 상태. 예상 출석(expectedAttendanceStatus)에 다른 값이 오면 요청 오류다. */
        val APPROVED_ATTENDANCE_STATUSES: Set<AttendanceStatus> =
            entries.map { it.attendanceStatus }.toSet() + AttendanceStatus.LATE_AND_EARLY_LEAVE

        /** [type] 사유를 지금 승인할 때의 결과. [usedLateAllowance] 는 이 사유서를 뺀 같은 회원·기수의 사용 횟수다. */
        fun of(
            type: AbsenceReasonType,
            usedLateAllowance: Int,
        ): AbsenceReasonReviewOutcome =
            when (type.category) {
                AbsenceReasonType.Category.EXCUSED -> EXCUSED
                AbsenceReasonType.Category.LATE_ALLOWANCE ->
                    if (usedLateAllowance < AbsenceReasonType.LATE_ALLOWANCE_LIMIT) {
                        LATE_ALLOWANCE
                    } else {
                        LIMIT_EXCEEDED_ABSENT
                    }
            }
    }
}
