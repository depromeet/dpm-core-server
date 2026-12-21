package core.domain.memberProfile.socialBadge.port.outbound

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge

interface SocialBadgePersistencePort {
    /** 멤버가 가진 모든 소셜뱃지를 저장 순서대로 반환한다. */
    fun findAllByMemberId(memberId: MemberId): List<SocialBadge>

    /** 멤버의 소셜뱃지를 전부 삭제하고 주어진 리스트로 덮어쓴다. 반환값은 저장된 결과. */
    fun replaceAll(
        memberId: MemberId,
        badges: List<SocialBadge>,
    ): List<SocialBadge>
}
