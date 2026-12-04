package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 받은 롤링페이퍼 목록(B3 받은 탭, 07-2 상세). 최신순. 상세 조회 API 없이 이 카드 데이터로 상세를 그린다")
data class MyReceivedRollingPapersResponse(
    val rollingPapers: List<MyReceivedRollingPaperItem>,
)

data class MyReceivedRollingPaperItem(
    val rollingPaperId: Long,
    @field:Schema(description = "보낸 사람 표시 정보")
    val sender: RollingPaperParticipantResponse,
    @field:Schema(description = "내용(전체, 최대 200자). 내가 받은 글이라 PRIVATE 도 전부 보인다")
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "안 읽은 새 메시지인지(read_at IS NULL). PATCH /{id}/read 와 짝")
    val isNew: Boolean,
    @field:Schema(description = "답장 가능 여부(서버 계산). 보낸 사람이 받을 수 있는 상태면 true — 작성 답장 검증과 같은 규칙")
    val canReply: Boolean,
    val createdAt: Instant,
)
