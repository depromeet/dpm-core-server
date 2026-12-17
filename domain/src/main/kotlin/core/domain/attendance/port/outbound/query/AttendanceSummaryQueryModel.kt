package core.domain.attendance.port.outbound.query

/**
 * 한 멤버의 한 기수 출석 집계(수료 판정 입력). 삭제된 세션/기록은 빼고 미인증은 세지 않는다.
 * 상태마다 한 칸에만 세므로 지각+조퇴는 lateCount·earlyLeaveCount·absentCount 에 다시 들어가지 않는다.
 *
 * @property totalSessionCount 기수의 삭제되지 않은 전체 세션 수(아직 열리지 않은 세션 포함)
 * @property earlyLeaveCount 조퇴(지각 없음) 수
 * @property lateAndEarlyLeaveCount 한 세션에서 지각과 조퇴가 함께 있는 수. 실제 결석(absentCount)과 따로 센다
 */
data class AttendanceSummaryQueryModel(
    val totalSessionCount: Int,
    val presentCount: Int,
    val lateCount: Int,
    val excusedAbsentCount: Int,
    val onlineAbsentCount: Int,
    val offlineAbsentCount: Int,
    val earlyLeaveCount: Int = 0,
    val lateAndEarlyLeaveCount: Int = 0,
) {
    val absentCount: Int
        get() = onlineAbsentCount + offlineAbsentCount
}
