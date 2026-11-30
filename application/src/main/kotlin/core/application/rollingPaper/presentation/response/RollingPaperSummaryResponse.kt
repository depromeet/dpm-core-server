package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "내 롤링페이퍼 요약('내 롤링페이퍼 {n}', 받은/보낸 탭 숫자)")
data class RollingPaperSummaryResponse(
    val receivedCount: Int,
    val sentCount: Int,
)
