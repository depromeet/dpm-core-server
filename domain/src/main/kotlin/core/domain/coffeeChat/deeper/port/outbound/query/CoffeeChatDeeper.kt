package core.domain.coffeeChat.deeper.port.outbound.query

import core.domain.member.enums.MemberPart
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType

/**
 * 열어둔 디퍼 목록의 한 줄. 이름·파트·팀은 회원 활동 정보에서, 소속은 명함에서 읽는다.
 */
data class CoffeeChatDeeper(
    val memberId: Long,
    /** 실명 */
    val name: String,
    /** 파트. 없으면 null(미배정) */
    val part: MemberPart?,
    /** 현재 기수 팀 번호. 없으면 null(미배정) */
    val teamNumber: Int?,
    /** 명함의 소속 구분. 입력하지 않았으면 null */
    val affiliationType: BusinessCardAffiliationType?,
    /** 명함의 소속명. 입력하지 않았으면 null */
    val affiliationName: String?,
)
