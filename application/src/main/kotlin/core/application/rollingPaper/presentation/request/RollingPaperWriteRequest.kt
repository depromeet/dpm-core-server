package core.application.rollingPaper.presentation.request

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤링페이퍼 작성 요청")
data class RollingPaperWriteRequest(
    @field:Schema(description = "받는 디퍼의 memberId")
    val receiverId: Long,
    @field:Schema(description = "편지지")
    val stationery: RollingPaperStationery,
    @field:Schema(description = "내용(최대 200자)")
    val content: String,
    @field:Schema(description = "공개 범위")
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "작성 화면마다 발급하는 UUID. 중복 전송 방지용(같은 값 재요청은 409)")
    val requestKey: String,
)
