package core.application.coffeeChat.deeper.presentation.response

import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeper
import core.domain.member.enums.MemberPart
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "커피챗을 열어둔 디퍼 한 명. 비어 있는 항목은 null 로 내려간다")
data class CoffeeChatDeeperResponse(
    val memberId: Long,
    @field:Schema(description = "실명")
    val name: String,
    // 열거값은 MemberPart 에서 생성된다. allowableValues 를 함께 적으면 문서에 값이 두 번씩 나온다.
    @field:Schema(description = "파트. 없으면 null(미배정)", nullable = true)
    val part: MemberPart?,
    @field:Schema(description = "현재 기수 팀 번호. 없으면 null(미배정)", nullable = true)
    val teamNumber: Int?,
    @field:Schema(description = "명함의 소속 구분(EMPLOYED: 재직, ENROLLED: 재학). 없으면 null", nullable = true)
    val affiliationType: BusinessCardAffiliationType?,
    @field:Schema(description = "명함의 소속명(회사명 또는 학교명). 없으면 null", nullable = true)
    val affiliationName: String?,
) {
    companion object {
        fun from(deeper: CoffeeChatDeeper): CoffeeChatDeeperResponse =
            CoffeeChatDeeperResponse(
                memberId = deeper.memberId,
                name = deeper.name,
                part = deeper.part,
                teamNumber = deeper.teamNumber,
                affiliationType = deeper.affiliationType,
                affiliationName = deeper.affiliationName,
            )
    }
}
