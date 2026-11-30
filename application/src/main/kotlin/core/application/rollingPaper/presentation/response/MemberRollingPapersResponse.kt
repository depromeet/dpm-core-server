package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "특정 디퍼가 받은 롤링페이퍼 목록(04 디퍼 페이지). viewFor 마스킹 적용. 프로필은 멤버 도메인 별도 API")
data class MemberRollingPapersResponse(
    val rollingPapers: List<MemberRollingPaperItem>,
)

data class MemberRollingPaperItem(
    val rollingPaperId: Long,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "내용. 비공개글이고 보는 사람이 작성자·수신자가 아니면 null(마스킹)")
    val content: String?,
    @field:Schema(description = "내가 쓴 글인지")
    val writtenByMe: Boolean,
    val createdAt: Instant,
)
