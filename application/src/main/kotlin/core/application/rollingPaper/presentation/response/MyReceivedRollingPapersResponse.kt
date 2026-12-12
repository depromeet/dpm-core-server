package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 받은 롤링페이퍼 목록. 최신순. 상세 조회 API 없이 이 목록으로 상세를 그린다")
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
    @field:Schema(description = "안 읽은 새 메시지인지. PATCH /{id}/read 와 짝")
    val isNew: Boolean,
    @field:Schema(description = "답장 가능 여부. 이벤트 진행 중이고 보낸 사람이 탈퇴·삭제되지 않았으면 true")
    val canReply: Boolean,
    @field:Schema(description = "이 글이 내가 보낸 글에 대한 답장인지(카드 우상단 답장 뱃지). 답장으로 작성된 글이면 true")
    val isReply: Boolean,
    val createdAt: Instant,
)
