package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperMemberEntity
import org.springframework.data.jpa.repository.JpaRepository

interface RollingPaperMemberJpaRepository : JpaRepository<RollingPaperMemberEntity, Long> {
    fun findByMemberId(memberId: Long): RollingPaperMemberEntity?

    fun findByExternalMemberId(externalMemberId: Long): RollingPaperMemberEntity?

    fun findByInviteSlug(inviteSlug: String): RollingPaperMemberEntity?
}
