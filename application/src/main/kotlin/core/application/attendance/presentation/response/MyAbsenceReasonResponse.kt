package core.application.attendance.presentation.response

import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonType
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

data class MyAbsenceReasonResponse(
    val contents: String,
    @field:Schema(description = "사유서 검토 상태", allowableValues = ["PENDING", "APPROVED", "REJECTED"])
    val status: String,
    /** 첨부 이미지 id, 표시 순서대로. 없으면 빈 목록. images 와 같은 순서이며 호환을 위해 유지 */
    val imageIds: List<Long>,
    /** 첨부 이미지와 원본 파일명, 표시 순서대로. 없으면 빈 목록. 조회 URL 은 GET /v3/images/{imageId} */
    val images: List<AbsenceReasonImageInfo>,
    val createdAt: LocalDateTime?,
    val updatedAt: LocalDateTime?,
    @field:Schema(description = "사유 유형. 정해진 선택지가 아닌 규정 도입 전 자유 입력 사유서는 null 일 수 있다")
    val reasonType: AbsenceReasonType? = null,
    @field:Schema(
        description =
            "승인 결과. EXCUSED(인정결석), LATE_ALLOWANCE(지각 인정), LIMIT_EXCEEDED_ABSENT(지각 인정 한도 초과로 결석). " +
                "승인이 아니거나 규정 도입 전 승인이면 null",
    )
    val reviewOutcome: AbsenceReasonReviewOutcome? = null,
)
