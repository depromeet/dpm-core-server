package core.application.rollingPaper.presentation.response

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/**
 * 친구 롤링페이퍼 페이지(04 디퍼 페이지·D3 초대링크 공용). 주인이 받은 롤페를 본다.
 * 04 는 이 owner 를 디퍼 프로필 카드로 그대로 쓴다(#776 프로필 API 를 따로 부르지 않는다).
 */
@Schema(description = "친구 롤링페이퍼 페이지(04·D3). 주인 프로필 + 받은 롤페 수 + 목록")
data class RollingPaperPageResponse(
    @field:Schema(description = "주인 표시(디퍼면 이름·기수·팀·파트, 비디퍼·외부인이면 이름만)")
    val owner: RollingPaperParticipantResponse,
    @field:Schema(description = "주인이 받은 롤페 수(현재 기수·숨김 제외)")
    val receivedCount: Int,
    val rollingPapers: List<RollingPaperPageItem>,
)

data class RollingPaperPageItem(
    val rollingPaperId: Long,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    @field:Schema(description = "이 카드를 보는 내가 썼는지('내가 쓴 것만' 토글). 비밀 카드여도 계산된다")
    val writtenByMe: Boolean,
    @field:Schema(description = "비밀 카드 여부(PRIVATE 글을 제3자가 봄). true 면 sender·content·createdAt 가 null")
    val isSecret: Boolean,
    @field:Schema(description = "보낸 사람 표시. 비밀 카드면 null")
    val sender: RollingPaperParticipantResponse?,
    @field:Schema(description = "내용. 비밀 카드면 null")
    val content: String?,
    @field:Schema(description = "작성 시각. 비밀 카드면 null")
    val createdAt: Instant?,
)
