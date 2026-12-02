package core.application.member.presentation.response

import core.domain.member.enums.MemberPart
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "디퍼 프로필 카드(04 마이페이지 상단). 이후 소셜 배지가 이 응답에 확장될 수 있다")
data class MemberProfileCardResponse(
    val memberId: Long,
    @field:Schema(description = "실명")
    val name: String,
    @field:Schema(description = "기수 번호(예: \"19\")")
    val cohort: String,
    @field:Schema(description = "팀 번호. 없으면 null(미배정)")
    val teamNumber: Int?,
    @field:Schema(
        description = "파트. 없으면 null(미배정)",
        allowableValues = ["WEB", "SERVER", "DESIGN", "IOS", "ANDROID"],
    )
    val part: MemberPart?,
)
