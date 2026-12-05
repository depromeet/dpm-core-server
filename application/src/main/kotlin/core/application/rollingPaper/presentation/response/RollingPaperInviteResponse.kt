package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 내 초대링크 발급 결과. slug 만 내려주고, 초대 경로(도메인·path)는 FE 가 붙인다(환경마다 달라서).
 */
@Schema(description = "롤링페이퍼 초대링크 발급 결과")
data class RollingPaperInviteResponse(
    @field:Schema(description = "초대링크용 slug(소문자+숫자 16자). FE 가 초대 경로에 붙여 쓴다")
    val inviteSlug: String,
)
