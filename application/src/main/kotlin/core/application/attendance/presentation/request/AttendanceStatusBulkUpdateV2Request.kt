package core.application.attendance.presentation.request

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotEmpty

/** 상태 이름만 받으며, 지원하지 않는 상태나 숫자는 역직렬화에서 400 으로 거절된다. */
data class AttendanceStatusBulkUpdateV2Request(
    @field:Schema(description = "바꿀 출석 상태", example = "EARLY_LEAVE")
    val attendanceStatus: AttendanceStatus,
    @field:NotEmpty
    @param:JsonSetter(contentNulls = Nulls.FAIL)
    val memberIds: List<Long>,
    @field:Schema(
        description = "잘못 입력한 기록을 고치는 요청이면 true. false(기본)면 대상 중 하나라도 기존 지각·조퇴가 사라지면 전체를 거절합니다.",
        example = "false",
    )
    val correction: Boolean = false,
) {
    fun toMemberIds(): List<MemberId> = memberIds.map { MemberId(it) }
}
