package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤페와 함께 초대장 보내기 — 만들기 결과")
data class RollingPaperGiftResponse(
    @field:Schema(description = "대기 중 롤페 id(pendingRollingPapers 의 giftId 와 같음). 링크에는 token 을 쓴다")
    val giftId: Long,
    @field:Schema(description = "롤페 링크용 값. 링크 경로에 넣어 공유한다")
    val token: String,
)
