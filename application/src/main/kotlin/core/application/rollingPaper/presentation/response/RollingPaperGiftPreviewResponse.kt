package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperGiftPreviewStatus
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤페와 함께 초대장 보내기 — 미리보기(비로그인 허용, 내용은 주지 않음)")
data class RollingPaperGiftPreviewResponse(
    @field:Schema(description = "보낸 사람 실명(B2 문구용)")
    val senderName: String,
    @field:Schema(
        description =
            "링크 상태. CLAIMABLE=받을 수 있음 / MINE=내가 보낸 링크 / CLAIMED_BY_ME=내가 이미 받음 / " +
                "CLAIMED_BY_OTHER=다른 사람이 받음 / EVENT_CLOSED=이벤트 종료",
    )
    val state: RollingPaperGiftPreviewStatus,
)
