package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤링페이퍼 작성 결과")
data class RollingPaperWriteResponse(
    val rollingPaperId: Long,
)
