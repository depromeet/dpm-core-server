package core.persistence.memberProfile.repository

import core.entity.memberProfile.SocialBadgeEntity
import org.springframework.data.jpa.repository.JpaRepository

interface SocialBadgeJpaRepository : JpaRepository<SocialBadgeEntity, Long> {
    fun findAllByMemberIdOrderBySocialBadgeIdAsc(memberId: Long): List<SocialBadgeEntity>

    fun deleteAllByMemberId(memberId: Long): Long
}
