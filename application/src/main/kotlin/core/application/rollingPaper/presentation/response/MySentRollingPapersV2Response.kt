package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "내가 보낸 롤링페이퍼 목록 v2. v1 보낸 목록 + 아직 아무도 받지 않은 대기 중 롤페")
data class MySentRollingPapersV2Response(
    @field:Schema(description = "받는 사람에게 전달된 보낸 롤페. 작성 시각 최신순")
    val rollingPapers: List<MySentRollingPaperItem>,
    @field:Schema(description = "확정했지만 아직 아무도 받지 않은 롤페. 작성 시각 최신순. 목록에서 지운 롤페는 제외")
    val pendingRollingPapers: List<PendingRollingPaperItem>,
)

@Schema(description = "대기 중(아직 안 받아간) 롤페")
data class PendingRollingPaperItem(
    val giftId: Long,
    @field:Schema(description = "링크의 token. '링크 다시 공유하기'에서 같은 링크를 다시 만들 때 쓴다(본인 보낸 목록에만 포함)")
    val token: String,
    @field:Schema(description = "보낸 사람이 입력한 받는 사람 이름. 받으면 이 목록에서 빠지고 rollingPapers 에 받은 사람 가입 이름으로 나타난다")
    val recipientName: String,
    val content: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "작성 시각(보낸 사람이 쓴 시각). 이 기준 최신순")
    val createdAt: Instant,
)
