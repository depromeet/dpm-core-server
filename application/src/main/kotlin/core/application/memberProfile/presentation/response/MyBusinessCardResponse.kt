package core.application.memberProfile.presentation.response

import com.fasterxml.jackson.annotation.JsonProperty
import core.application.member.presentation.response.MemberProfileCardResponse
import core.domain.member.enums.MemberPart
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description =
        "내 명함(등록·수정 화면용). 아직 등록하지 않았으면 registered=false 이고 소속·소개는 null, 관심사는 빈 리스트다. " +
            "이름·기수·팀·파트·소셜 링크는 등록 여부와 관계없이 현재 값을 내려준다",
)
data class MyBusinessCardResponse(
    @field:Schema(description = "명함 등록 여부. 한 번이라도 저장했으면 true(모든 항목을 비워 저장해도 true)")
    val registered: Boolean,
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않는다. 이름과 설명을 getter 에 직접 붙인다.
    @get:JsonProperty("isPublic")
    @get:Schema(description = "명함 공개 여부. 처음 등록하면 true 다. 아직 등록하지 않았으면 null", nullable = true)
    val isPublic: Boolean?,
    val memberId: Long,
    @field:Schema(description = "실명(수정 불가)")
    val name: String,
    @field:Schema(description = "기수 번호(예: \"19\", 수정 불가)")
    val cohort: String,
    @field:Schema(description = "팀 번호(수정 불가). 없으면 null(미배정)", nullable = true)
    val teamNumber: Int?,
    // 열거값은 MemberPart 에서 생성된다. allowableValues 를 함께 적으면 문서에 값이 두 번씩 나온다.
    @field:Schema(description = "파트(수정 불가). 없으면 null(미배정)", nullable = true)
    val part: MemberPart?,
    @field:Schema(description = "소속 구분(EMPLOYED: 재직, ENROLLED: 재학). 없으면 null", nullable = true)
    val affiliationType: BusinessCardAffiliationType?,
    @field:Schema(description = "소속명(회사명 또는 학교명). 없으면 null", nullable = true)
    val affiliationName: String?,
    @field:Schema(description = "소개. 없으면 null", nullable = true)
    val introduction: String?,
    @field:Schema(description = "관심사 목록(저장한 순서). 없으면 빈 리스트")
    val interests: List<String>,
    @field:Schema(description = "마이페이지에 등록한 소셜 링크(저장한 순서). 명함에서 수정할 수 없다. 없으면 빈 리스트")
    val socialBadges: List<SocialBadgeResponse>,
) {
    companion object {
        fun of(
            profile: MemberProfileCardResponse,
            card: BusinessCard?,
            socialBadges: List<SocialBadge>,
        ): MyBusinessCardResponse =
            MyBusinessCardResponse(
                registered = card != null,
                isPublic = card?.isPublic,
                memberId = profile.memberId,
                name = profile.name,
                cohort = profile.cohort,
                teamNumber = profile.teamNumber,
                part = profile.part,
                affiliationType = card?.affiliationType,
                affiliationName = card?.affiliationName,
                introduction = card?.introduction,
                interests = card?.interests.orEmpty(),
                socialBadges = socialBadges.map(SocialBadgeResponse::from),
            )
    }
}
