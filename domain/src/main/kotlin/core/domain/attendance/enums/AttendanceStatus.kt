package core.domain.attendance.enums

enum class AttendanceStatus {
    PENDING,
    PRESENT,
    LATE,
    ABSENT,
    EXCUSED_ABSENT,
    ;

    /** 실제로 세션에 참여한 상태 */
    val participated: Boolean
        get() = this == PRESENT || this == LATE
}
