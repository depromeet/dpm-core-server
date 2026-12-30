package core.application.memberProfile.presentation.response

import core.application.member.presentation.response.MemberProfileCardResponse
import core.domain.member.enums.MemberPart
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "다른 디퍼에게 보이는 명함. 비어 있는 항목은 null 또는 빈 리스트로 내려간다")
data class BusinessCardResponse(
    val memberId: Long,
    @field:Schema(description = "실명")
    val name: String,
    @field:Schema(description = "기수 번호(예: \"19\")")
    val cohort: String,
    @field:Schema(description = "팀 번호. 없으면 null(미배정)", nullable = true)
    val teamNumber: Int?,
    // 열거값은 MemberPart 에서 생성된다. allowableValues 를 함께 적으면 문서에 값이 두 번씩 나온다.
    @field:Schema(description = "파트. 없으면 null(미배정)", nullable = true)
    val part: MemberPart?,
    @field:Schema(description = "소속 구분(EMPLOYED: 재직, ENROLLED: 재학). 없으면 null", nullable = true)
    val affiliationType: BusinessCardAffiliationType?,
    @field:Schema(description = "소속명(회사명 또는 학교명). 없으면 null", nullable = true)
    val affiliationName: String?,
    @field:Schema(description = "소개. 없으면 null", nullable = true)
    val introduction: String?,
    @field:Schema(description = "관심사 목록(저장한 순서). 없으면 빈 리스트")
    val interests: List<String>,
    @field:Schema(description = "마이페이지에 등록한 소셜 링크(저장한 순서). 등록한 것만 내려가고 없으면 빈 리스트")
    val socialBadges: List<SocialBadgeResponse>,
) {
    companion object {
        fun of(
            profile: MemberProfileCardResponse,
            card: BusinessCard,
            socialBadges: List<SocialBadge>,
        ): BusinessCardResponse =
            BusinessCardResponse(
                memberId = profile.memberId,
                name = profile.name,
                cohort = profile.cohort,
                teamNumber = profile.teamNumber,
                part = profile.part,
                affiliationType = card.affiliationType,
                affiliationName = card.affiliationName,
                introduction = card.introduction,
                interests = card.interests,
                socialBadges = socialBadges.map(SocialBadgeResponse::from),
            )
    }
}
