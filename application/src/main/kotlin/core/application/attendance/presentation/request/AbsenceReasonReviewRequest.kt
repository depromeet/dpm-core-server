package core.application.attendance.presentation.request

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.attendance.enums.AttendanceStatus
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "결석 사유서 검토(승인/반려) 요청")
data class AbsenceReasonReviewRequest(
    @Schema(description = "승인 여부 (true: 승인, false: 반려)", example = "true")
    @param:JsonProperty(required = true)
    @param:JsonSetter(nulls = Nulls.FAIL)
    val approved: Boolean,
    @field:Schema(description = "정정할 사유서를 조회할 때 받은 reviewVersion. 이미 심사한 사유서를 정정할 때 필수")
    val expectedReviewVersion: String? = null,
    @field:Schema(
        description = "승인에서 반려로 정정할 때 지정할 출석 상태. PENDING은 코드 인증 재개를 요청",
        allowableValues = ["ABSENT", "PRESENT", "LATE", "PENDING"],
    )
    val finalAttendanceStatus: AttendanceStatus? = null,
    @field:Schema(
        description =
            "승인할 때 사유 유형. 내용이 정해진 선택지와 같으면 생략하고(다르면 ATTENDANCE-400-11), " +
                "유형을 알 수 없는 자유 입력 사유서를 승인할 때만 운영진이 고른 유형을 넣는다(없으면 ATTENDANCE-400-10)",
    )
    val reasonType: AbsenceReasonType? = null,
    @field:Schema(
        description =
            "승인할 때 화면에 보여준 예상 출석 상태(approvalPreview 의 attendanceStatus). " +
                "다른 주차 심사로 결과가 달라졌으면 ATTENDANCE-409-07 로 거절한다. 생략하면 확인하지 않는다",
        allowableValues = ["EXCUSED_ABSENT", "LATE", "ABSENT"],
    )
    val expectedAttendanceStatus: AttendanceStatus? = null,
)
