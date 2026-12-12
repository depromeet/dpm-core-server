package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperEventStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "롤링페이퍼 이벤트 기간·상태. 홈 배너·작성 버튼 노출 판단용")
data class RollingPaperEventResponse(
    @field:Schema(description = "이벤트 시작 시각. UTC(Instant, ISO-8601 Z), FE에서 KST로 변환해 표시")
    val startAt: Instant,
    @field:Schema(description = "이벤트 종료 시각. UTC(Instant, ISO-8601 Z), FE에서 KST로 변환해 표시")
    val endAt: Instant,
    @field:Schema(description = "이벤트 상태", allowableValues = ["BEFORE", "OPEN", "CLOSED"])
    val status: RollingPaperEventStatus,
    @field:Schema(description = "서버 기준 현재 시각(클라이언트 시계 보정용). UTC(Instant, ISO-8601 Z), FE에서 KST로 변환해 표시")
    val serverNow: Instant,
)
