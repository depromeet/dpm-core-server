package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 보낸 롤링페이퍼 목록(07 보낸 탭). 최신순. 읽음 여부는 노출하지 않음")
data class MySentRollingPapersResponse(
    val rollingPapers: List<MySentRollingPaperItem>,
)

data class MySentRollingPaperItem(
    val rollingPaperId: Long,
    val receiver: RollingPaperReceiverInfo,
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val createdAt: Instant,
)

@Schema(description = "받는 사람 정보")
data class RollingPaperReceiverInfo(
    val memberId: Long,
    val name: String,
    val cohort: Int?,
    val teamNumber: Int?,
    val part: String?,
)
