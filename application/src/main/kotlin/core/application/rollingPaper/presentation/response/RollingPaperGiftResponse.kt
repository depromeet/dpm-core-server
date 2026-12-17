package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤페와 함께 초대장 보내기 — 만들기 결과")
data class RollingPaperGiftResponse(
    @field:Schema(description = "선물(초대장과 함께 보내는 롤페) id")
    val giftId: Long,
    @field:Schema(description = "롤페 링크용 값. 링크 경로에 넣어 공유한다")
    val token: String,
)
