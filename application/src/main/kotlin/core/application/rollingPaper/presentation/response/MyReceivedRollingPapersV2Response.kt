package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 받은 롤링페이퍼 목록 v2. v1 항목 + fromGift·hasReplied")
data class MyReceivedRollingPapersV2Response(
    val rollingPapers: List<MyReceivedRollingPaperV2Item>,
)

data class MyReceivedRollingPaperV2Item(
    val rollingPaperId: Long,
    @field:Schema(description = "보낸 사람 표시 정보")
    val sender: RollingPaperParticipantResponse,
    @field:Schema(description = "내용(전체, 최대 200자). 내가 받은 글이라 PRIVATE 도 전부 보인다")
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "안 읽은 새 메시지인지")
    val isNew: Boolean,
    @field:Schema(description = "답장 가능 여부. 이벤트 진행 중이고 보낸 사람이 탈퇴·삭제되지 않았으면 true")
    val canReply: Boolean,
    @field:Schema(description = "이 글이 내가 보낸 글에 대한 답장인지(카드 우상단 답장 뱃지)")
    val isReply: Boolean,
    @field:Schema(description = "링크(롤페와 함께 초대장)로 받은 롤페인지")
    val fromGift: Boolean,
    @field:Schema(description = "내가 이 롤페에 답장한 적 있는지. fromGift && !hasReplied 면 '답장하기', 아니면 '이어서 답장하기'")
    val hasReplied: Boolean,
    val createdAt: Instant,
)
