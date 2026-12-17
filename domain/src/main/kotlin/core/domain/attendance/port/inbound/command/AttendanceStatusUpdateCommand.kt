package core.domain.attendance.port.inbound.command

import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId

/**
 * @property correction 잘못 입력한 기록을 고치는 요청. false 면 기존 지각·조퇴를 덮어써 지우는 변경을 거절한다.
 */
data class AttendanceStatusUpdateCommand(
    val sessionId: SessionId,
    val memberId: MemberId,
    val attendanceStatus: AttendanceStatus,
    val correction: Boolean = false,
)
