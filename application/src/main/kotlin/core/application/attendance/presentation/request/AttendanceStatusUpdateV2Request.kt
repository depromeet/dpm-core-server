package core.application.attendance.presentation.request

import core.domain.attendance.enums.AttendanceStatus
import io.swagger.v3.oas.annotations.media.Schema

/** 상태 이름만 받으며, 지원하지 않는 상태나 숫자는 역직렬화에서 400 으로 거절된다. */
data class AttendanceStatusUpdateV2Request(
    @field:Schema(
        description = "바꿀 출석 상태. 지각과 조퇴가 함께 있으면 LATE_AND_EARLY_LEAVE",
        example = "EARLY_LEAVE",
    )
    val attendanceStatus: AttendanceStatus,
    @field:Schema(
        description =
            "잘못 입력한 기록을 고치는 요청이면 true. false(기본)면 지각 기록에 EARLY_LEAVE, " +
                "조퇴 기록에 LATE 를 보내 기존 기록이 사라지는 변경을 409(ATTENDANCE-409-08)로 거절합니다.",
        example = "false",
    )
    val correction: Boolean = false,
)
