package core.domain.attendance.enums

enum class AttendanceStatus {
    PENDING,
    PRESENT,
    LATE,
    ABSENT,
    EXCUSED_ABSENT,

    /** 출석 후 조퇴. 운영진만 기록한다. 수료 판정에서 결석 0.5회 */
    EARLY_LEAVE,

    /** 한 세션에서 지각하고 조퇴까지 함. 실제 결석과 구분해 저장하고, 수료 판정에서 결석 1회 */
    LATE_AND_EARLY_LEAVE,
    ;

    /** 지각이 포함된 상태 */
    val includesLate: Boolean
        get() = this == LATE || this == LATE_AND_EARLY_LEAVE

    /** 조퇴가 포함된 상태 */
    val includesEarlyLeave: Boolean
        get() = this == EARLY_LEAVE || this == LATE_AND_EARLY_LEAVE

    /** 실제로 세션에 참여한 상태 */
    val participated: Boolean
        get() = this == PRESENT || includesLate || includesEarlyLeave

    /**
     * 정정 없이 [target]으로 바꾸면 기존 지각·조퇴 중 하나가 사라지는지. 지각 기록에 조퇴만, 조퇴 기록에 지각만 덮어쓰는 경우다.
     * 둘이 함께 있으면 [LATE_AND_EARLY_LEAVE]로 합치고, 잘못 입력한 기록은 정정으로 바꾼다.
     */
    fun dropsLateOrEarlyLeaveBy(target: AttendanceStatus): Boolean =
        (target == EARLY_LEAVE && includesLate) || (target == LATE && includesEarlyLeave)

    /**
     * 승인된 사유서가 반영한 출석이 이 상태일 때 [actual]이 그 결과와 맞는지.
     * 지각 인정 승인에 조퇴가 더해진 [LATE_AND_EARLY_LEAVE]도 지각을 지키므로 맞는 것으로 본다.
     */
    fun acceptsAsApproved(actual: AttendanceStatus): Boolean =
        actual == this || (this == LATE && actual == LATE_AND_EARLY_LEAVE)

    /** 승인 결과(이 상태)를 반영할 때 [current]의 조퇴를 지키는 출석. 지각 인정에 조퇴가 있으면 [LATE_AND_EARLY_LEAVE]로 합친다. */
    fun keepingEarlyLeaveOf(current: AttendanceStatus?): AttendanceStatus =
        if (this == LATE && current?.includesEarlyLeave == true) LATE_AND_EARLY_LEAVE else this

    companion object {
        /** 운영진이 조퇴를 기록할 때 출석 인증 시각을 지우지 않는 상태 */
        val EARLY_LEAVE_STATUSES: Set<AttendanceStatus> = setOf(EARLY_LEAVE, LATE_AND_EARLY_LEAVE)
    }
}
