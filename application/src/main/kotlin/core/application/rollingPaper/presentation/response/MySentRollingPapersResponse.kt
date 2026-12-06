package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 보낸 롤링페이퍼 목록. 최신순. 읽음 여부·답장 여부는 노출하지 않음")
data class MySentRollingPapersResponse(
    val rollingPapers: List<MySentRollingPaperItem>,
)

data class MySentRollingPaperItem(
    val rollingPaperId: Long,
    @field:Schema(description = "받는 사람 표시 정보")
    val receiver: RollingPaperParticipantResponse,
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val createdAt: Instant,
)
