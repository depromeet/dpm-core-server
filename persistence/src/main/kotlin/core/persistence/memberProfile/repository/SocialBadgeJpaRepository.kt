package core.persistence.memberProfile.repository

import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.entity.memberProfile.SocialBadgeEntity
import org.springframework.data.jpa.repository.JpaRepository

interface SocialBadgeJpaRepository : JpaRepository<SocialBadgeEntity, Long> {
    fun findAllByMemberIdOrderBySocialBadgeIdAsc(memberId: Long): List<SocialBadgeEntity>

    fun findByMemberIdAndType(
        memberId: Long,
        type: SocialBadgeType,
    ): SocialBadgeEntity?

    fun deleteAllByMemberId(memberId: Long): Long

    fun deleteByMemberIdAndType(
        memberId: Long,
        type: SocialBadgeType,
    ): Long
}
