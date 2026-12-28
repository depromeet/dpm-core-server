package core.application.attendance.presentation.response

import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.attendance.enums.AttendanceStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

data class SessionAbsenceReasonsResponse(
    val reasons: List<SessionAbsenceReasonItem>,
)

data class SessionAbsenceReasonItem(
    val memberId: Long,
    val memberName: String,
    val contents: String,
    @field:Schema(description = "사유서 검토 상태", allowableValues = ["PENDING", "APPROVED", "REJECTED"])
    val status: String,
    /** 첨부 이미지 id, 표시 순서대로. 없으면 []. images 와 같은 순서이며 호환을 위해 유지 */
    val imageIds: List<Long>,
    /** 첨부 이미지와 원본 파일명, 표시 순서대로. 없으면 []. 조회 URL: GET /v3/images/{imageId}, 다운로드: GET /v3/images/{imageId}/download */
    val images: List<AbsenceReasonImageInfo>,
    val createdAt: LocalDateTime?,
    val updatedAt: LocalDateTime?,
    @field:Schema(description = "심사 정정에 필요한 버전. 조회한 문자열을 해석하거나 바꾸지 않고 expectedReviewVersion에 그대로 전달")
    val reviewVersion: String,
    @field:Schema(description = "사유 유형. 내용이 정해진 선택지와 다른 규정 도입 전 자유 입력 사유서는 운영진이 정하기 전까지 null")
    val reasonType: AbsenceReasonType?,
    @field:Schema(description = "승인 결과. 승인 상태에서만 값이 있고 규정 도입 전 승인은 null(인정결석으로 반영됨)")
    val reviewOutcome: AbsenceReasonReviewOutcome?,
    @field:Schema(description = "운영진 승인 완료 시각 (KST). 지각 인정 한도를 셀 때 쓰는 승인 순서")
    val approvedAt: LocalDateTime?,
    @field:Schema(description = "이 회원의 같은 기수 지각 인정 사용 현황 (조회 시점)")
    val lateAllowance: LateAllowanceUsage,
    @field:Schema(
        description =
            "지금 승인할 때의 예상 결과. 내용이 선택지와 같으면 그 유형 하나, 자유 입력 사유서면 고를 수 있는 모든 유형" +
                "(운영진이 이미 정한 유형은 reasonType). " +
                "승인 요청의 reasonType·expectedAttendanceStatus 에 그대로 쓴다. " +
                "규정 도입 전에 승인된 사유서(reviewOutcome 없음)는 재승인해도 바뀌지 않고, 삭제된 세션은 심사할 수 없어 비어 있다. " +
                "출석 기록이 없거나 지금 쓰지 않는 상태면 승인할 수 없어 비어 있다. " +
                "이미 참여한 기록(PRESENT, LATE, EARLY_LEAVE, LATE_AND_EARLY_LEAVE)이 있는 세션은 " +
                "지각 인정 유형으로 승인할 수 없어(ATTENDANCE-409-09) 그 유형을 뺀다. " +
                "PENDING·REJECTED 인 선택지 사유서면 비어 있고 자유 입력 사유서면 출석 인정 유형만 남는다",
    )
    val approvalPreview: List<ApprovalPreview>,
    @field:Schema(
        description =
            "승인할 때 approvalPreview 의 유형 중 하나를 reasonType 으로 골라야 하는 자유 입력 사유서인지. " +
                "전에 정한 유형을 출석 기록 때문에 쓸 수 없을 때도 true. 승인할 수 있는 유형이 없으면(approvalPreview 가 비면) false",
    )
    val requiresReasonType: Boolean,
    @field:Schema(description = "한도 초과 결석이고 지금 지각 인정 한도가 비어 재심사하면 지각이 되는지. 출석 기록 때문에 승인할 수 없으면 false")
    val reReviewAvailable: Boolean,
)

@Schema(description = "사유 유형별 승인 예상 결과")
data class ApprovalPreview(
    @field:Schema(description = "사유 유형")
    val reasonType: AbsenceReasonType,
    @field:Schema(description = "선택지 문구", example = "회사 출장·워크숍")
    val label: String,
    @field:Schema(description = "승인 결과")
    val reviewOutcome: AbsenceReasonReviewOutcome,
    @field:Schema(
        description = "승인 후 출석 상태. 지각 인정으로 승인된 뒤 조퇴가 더해진 사유서를 재심사하면 LATE_AND_EARLY_LEAVE",
        example = "LATE",
        allowableValues = ["EXCUSED_ABSENT", "LATE", "ABSENT", "LATE_AND_EARLY_LEAVE"],
    )
    val attendanceStatus: AttendanceStatus,
)
