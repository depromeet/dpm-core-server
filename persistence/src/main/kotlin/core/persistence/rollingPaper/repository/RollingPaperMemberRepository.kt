package core.persistence.rollingPaper.repository

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.entity.rollingPaper.RollingPaperMemberEntity
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class RollingPaperMemberRepository(
    private val rollingPaperMemberJpaRepository: RollingPaperMemberJpaRepository,
) : RollingPaperMemberPersistencePort {
    override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember =
        rollingPaperMemberJpaRepository.save(RollingPaperMemberEntity.from(rollingPaperMember)).toDomain()

    override fun findById(id: RollingPaperMemberId): RollingPaperMember? =
        rollingPaperMemberJpaRepository.findByIdOrNull(id.value)?.toDomain()

    override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            rollingPaperMemberJpaRepository.findAllById(ids.map { it.value }).map { it.toDomain() }
        }

    override fun findByMemberId(memberId: MemberId): RollingPaperMember? =
        rollingPaperMemberJpaRepository.findByMemberId(memberId.value)?.toDomain()

    override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? =
        rollingPaperMemberJpaRepository.findByExternalMemberId(externalMemberId.value)?.toDomain()

    override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? =
        rollingPaperMemberJpaRepository.findByInviteSlug(inviteSlug)?.toDomain()
}
