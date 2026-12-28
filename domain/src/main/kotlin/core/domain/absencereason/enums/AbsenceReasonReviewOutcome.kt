package core.domain.absencereason.enums

import core.domain.attendance.enums.AttendanceStatus

/**
 * 승인된 사유서가 출석에 반영한 결과. 반려·검토 대기와 규정 도입 전 승인은 null 이다.
 *
 * - [EXCUSED]: 출석 인정(EXCUSED_ABSENT)
 * - [LATE_ALLOWANCE]: 지각 인정 한도를 한 번 사용해 지각(LATE)
 * - [LIMIT_EXCEEDED_ABSENT]: 증빙은 유효하지만 지각 인정 한도를 넘어 결석(ABSENT)
 */
enum class AbsenceReasonReviewOutcome(
    val attendanceStatus: AttendanceStatus,
) {
    EXCUSED(AttendanceStatus.EXCUSED_ABSENT),
    LATE_ALLOWANCE(AttendanceStatus.LATE),
    LIMIT_EXCEEDED_ABSENT(AttendanceStatus.ABSENT),
    ;

    companion object {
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
