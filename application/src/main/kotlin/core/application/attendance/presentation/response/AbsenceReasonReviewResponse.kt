package core.application.attendance.presentation.response

import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonType
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "결석 사유서 심사 결과")
data class AbsenceReasonReviewResponse(
    @field:Schema(description = "이번 요청으로 사유서·출석이 바뀌었는지. false 면 이미 같은 결과라 아무것도 바꾸지 않았다")
    val changed: Boolean,
    @field:Schema(description = "심사 후 사유서 상태", allowableValues = ["PENDING", "APPROVED", "REJECTED"])
    val status: String,
    @field:Schema(description = "저장된 사유 유형. 규정 도입 전 자유 입력 사유서는 null 일 수 있다")
    val reasonType: AbsenceReasonType?,
    @field:Schema(description = "승인 결과. 반려·검토 대기와 규정 도입 전 승인은 null")
    val reviewOutcome: AbsenceReasonReviewOutcome?,
    @field:Schema(description = "다음 정정에 쓸 reviewVersion")
    val reviewVersion: String,
    @field:Schema(description = "심사 후 이 회원의 같은 기수 지각 인정 사용 현황")
    val lateAllowance: LateAllowanceUsage,
    @field:Schema(
        description = "이번 정정으로 비운 지각 인정 횟수(지각 인정 승인을 취소하거나 다른 결과로 바꾸면 1, 아니면 0)",
        example = "1",
    )
    val freedLateAllowance: Int,
    @field:Schema(
        description =
            "지각 인정 승인을 취소해 한도가 비었을 때의 재심사 후보(한도 초과 결석), 승인 순서대로. " +
                "모달을 닫으면 결석 그대로 유지되고, 후보의 reviewVersion 으로 승인을 다시 요청할 때만 바뀐다",
    )
    val reReviewCandidates: List<ReReviewCandidate>,
)

@Schema(description = "회원·기수별 지각 인정 사용 현황")
data class LateAllowanceUsage(
    @field:Schema(description = "승인 순서로 지각 인정에 사용한 횟수", example = "1")
    val used: Int,
    @field:Schema(description = "지각 인정 한도", example = "2")
    val limit: Int,
)

@Schema(description = "지각 인정 한도가 비어 다시 심사할 수 있는 한도 초과 결석 사유서")
data class ReReviewCandidate(
    @field:Schema(description = "세션 id (심사 화면 이동·재심사 경로)", example = "12")
    val sessionId: Long,
    @field:Schema(description = "주차", example = "5")
    val week: Int,
    @field:Schema(description = "회원 id", example = "34")
    val memberId: Long,
    @field:Schema(description = "회원 이름")
    val memberName: String,
    @field:Schema(description = "사유서 내용")
    val contents: String,
    @field:Schema(description = "사유 유형")
    val reasonType: AbsenceReasonType?,
    @field:Schema(description = "현재 승인 결과 (LIMIT_EXCEEDED_ABSENT)")
    val reviewOutcome: AbsenceReasonReviewOutcome?,
    @field:Schema(description = "현재 출석 상태. 기록이 없거나 지금 쓰지 않는 상태면 null 이고 재심사할 수 없다", example = "ABSENT")
    val attendanceStatus: String?,
    @field:Schema(description = "승인 완료 시각 (KST)")
    val approvedAt: LocalDateTime?,
    @field:Schema(description = "재심사 요청의 expectedReviewVersion 에 넣을 값")
    val reviewVersion: String,
)
