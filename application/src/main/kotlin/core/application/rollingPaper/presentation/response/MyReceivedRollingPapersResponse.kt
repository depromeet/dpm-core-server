package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 받은 롤링페이퍼 목록(07 받은 탭). 최신순")
data class MyReceivedRollingPapersResponse(
    val rollingPapers: List<MyReceivedRollingPaperItem>,
)

data class MyReceivedRollingPaperItem(
    val rollingPaperId: Long,
    val sender: RollingPaperSenderInfo,
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "아직 안 읽은 새 메시지인지")
    val isNew: Boolean,
    val createdAt: Instant,
)

@Schema(description = "보낸 사람 정보. 탈퇴한 디퍼는 표시명만 주고 프로필 이동 불가")
data class RollingPaperSenderInfo(
    @field:Schema(description = "탈퇴 시 null")
    val memberId: Long?,
    val displayName: String,
    val cohort: Int?,
    val teamNumber: Int?,
    val part: String?,
    val withdrawn: Boolean,
)
