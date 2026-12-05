package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 초대장 첫 화면(D1). 비로그인으로도 열리고 카톡 미리보기 생성에도 쓰일 수 있어
 * memberId·참여자 id·이메일 등 개인 식별 정보를 절대 넣지 않는다.
 */
@Schema(description = "초대장 첫 화면(D1, 비로그인 허용)")
data class RollingPaperInvitePreviewResponse(
    @field:Schema(description = "초대장 주인 이름")
    val ownerName: String,
    @field:Schema(description = "주인이 받은 롤페 수(현재 기수·숨김 제외)")
    val receivedCount: Int,
    @field:Schema(description = "로그인했고 내 초대장이면 true. 비로그인이면 false")
    val isMine: Boolean,
)
