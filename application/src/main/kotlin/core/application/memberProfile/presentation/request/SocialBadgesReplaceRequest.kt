package core.application.memberProfile.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull

@Schema(description = "소셜뱃지 세트 교체 요청. 요청 바디로 완전 덮어쓴다(빈 리스트면 전부 삭제)")
data class SocialBadgesReplaceRequest(
    @field:NotNull(message = "badges 는 필수입니다")
    @field:Valid
    @field:Schema(description = "저장할 소셜뱃지 리스트. 같은 type 중복 금지")
    val badges: List<SocialBadgeItemRequest>?,
)
