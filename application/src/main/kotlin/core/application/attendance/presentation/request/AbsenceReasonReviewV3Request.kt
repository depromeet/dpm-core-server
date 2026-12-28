package core.application.attendance.presentation.request

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.attendance.enums.AttendanceStatus
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "결석 사유서 검토(승인/반려/재심사) 요청")
data class AbsenceReasonReviewV3Request(
    @field:Schema(
        description = "승인 여부 (true: 승인, false: 반려)",
        example = "true",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    @param:JsonProperty(required = true)
    @param:JsonSetter(nulls = Nulls.FAIL)
    val approved: Boolean,
    @field:Schema(
        requiredMode = Schema.RequiredMode.REQUIRED,
        description =
            "운영진이 확인한 사유서의 reviewVersion(사유서 목록 또는 재심사 후보 응답). 최초 심사에도 필수이며, " +
                "확인한 뒤 제출자가 내용·증빙을 바꿨거나 다른 운영진이 먼저 심사했으면 ATTENDANCE-409-05 로 거절한다",
        example = "123:PENDING:2026-11-28T06:00:00Z",
    )
    @param:JsonProperty(required = true)
    @param:JsonSetter(nulls = Nulls.FAIL)
    val expectedReviewVersion: String,
    @field:Schema(
        description = "승인에서 반려로 정정할 때 지정할 출석 상태. PENDING은 코드 인증 재개를 요청",
        allowableValues = ["ABSENT", "PRESENT", "LATE", "PENDING", "EARLY_LEAVE", "LATE_AND_EARLY_LEAVE"],
    )
    val finalAttendanceStatus: AttendanceStatus? = null,
    @field:Schema(
        description =
            "승인할 때 사유 유형. 내용이 정해진 선택지와 같으면 생략하고(다르면 ATTENDANCE-400-11), " +
                "자유 입력 사유서는 운영진이 고른 유형을 넣는다. 생략하면 전에 정한 유형을 쓰고, 그것도 없으면 ATTENDANCE-400-10",
    )
    val reasonType: AbsenceReasonType? = null,
    @field:Schema(
        description =
            "승인할 때 화면에 보여준 예상 출석 상태(approvalPreview 의 attendanceStatus). " +
                "다른 주차 심사나 출석 기록 변경으로 결과가 달라졌으면 ATTENDANCE-409-07 로 거절한다. 생략하면 확인하지 않는다. " +
                "승인으로 나올 수 없는 상태(PENDING, PRESENT 등)는 ATTENDANCE-400-06",
        allowableValues = ["EXCUSED_ABSENT", "LATE", "ABSENT", "LATE_AND_EARLY_LEAVE"],
    )
    val expectedAttendanceStatus: AttendanceStatus? = null,
)
