package core.domain.member.port.outbound.query

import core.domain.member.enums.MemberPart

/**
 * 디퍼 프로필 카드(04 마이페이지 상단). 현재 기수 활동 회원일 때만 조회된다.
 * 기수 번호는 조회 시점의 활성 기수라 여기 담지 않고 조회 측에서 붙인다.
 */
data class MemberProfileCard(
    val memberId: Long,
    /** 실명 */
    val name: String,
    /** 현재 기수 팀 번호. 없으면 null(미배정) */
    val teamNumber: Int?,
    /** 파트. 없으면 null(미배정) */
    val part: MemberPart?,
)
