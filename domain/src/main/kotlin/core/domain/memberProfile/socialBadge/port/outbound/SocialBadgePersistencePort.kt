package core.domain.memberProfile.socialBadge.port.outbound

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType

interface SocialBadgePersistencePort {
    /** 멤버가 가진 모든 소셜뱃지를 반환한다. 정렬은 애플리케이션에서 enum 선언 순서로 처리한다. */
    fun findAllByMemberId(memberId: MemberId): List<SocialBadge>

    /** 멤버의 특정 타입 소셜뱃지 하나를 반환한다. 없으면 null. */
    fun findByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): SocialBadge?

    /** 멤버의 소셜뱃지를 전부 삭제하고 주어진 리스트로 덮어쓴다. 반환값은 저장된 결과. */
    fun replaceAll(
        memberId: MemberId,
        badges: List<SocialBadge>,
    ): List<SocialBadge>

    /** 멤버의 특정 타입 소셜뱃지를 삭제한다. 삭제된 행 수를 반환한다(0 이면 대상 없음). */
    fun deleteByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): Int
}
