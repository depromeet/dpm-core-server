package core.application.rollingPaper.presentation.request

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤링페이퍼 신고 요청")
data class RollingPaperReportRequest(
    // TODO(#772): 신고 사유 목록이 미정이라 임시로 String 으로 둔다. 확정되면 enum 으로 교체.
    @field:Schema(description = "신고 사유(사유 목록 미정 — 임시 String)")
    val reason: String,
    @field:Schema(description = "직접 입력 사유. '직접 입력'을 고른 경우 필수")
    val detail: String? = null,
)
