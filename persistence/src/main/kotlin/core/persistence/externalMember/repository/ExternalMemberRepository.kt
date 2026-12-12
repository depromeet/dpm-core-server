package core.persistence.externalMember.repository

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
import core.entity.externalMember.ExternalMemberEntity
import core.persistence.rollingPaper.repository.deleteRollingPaperParticipant
import org.jooq.DSLContext
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ExternalMemberRepository(
    private val dsl: DSLContext,
    private val externalMemberJpaRepository: ExternalMemberJpaRepository,
) : ExternalMemberPersistencePort {
    override fun save(externalMember: ExternalMember): ExternalMember =
        externalMemberJpaRepository.save(ExternalMemberEntity.from(externalMember)).toDomain()

    override fun findById(id: ExternalMemberId): ExternalMember? =
        externalMemberJpaRepository.findByIdOrNull(id.value)?.toDomain()

    override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            externalMemberJpaRepository.findAllById(ids.map { it.value }).map { it.toDomain() }
        }

    override fun findLockedByProviderAndExternalId(
        provider: OAuthProvider,
        externalId: String,
    ): ExternalMember? =
        externalMemberJpaRepository
            .findLockedByProviderAndExternalId(provider.name, externalId)
            ?.toDomain()

    override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? =
        externalMemberJpaRepository.findLockedById(id.value)?.toDomain()

    override fun findByIdForShare(id: ExternalMemberId): ExternalMember? =
        externalMemberJpaRepository.findSharedById(id.value)?.toDomain()

    override fun hardDelete(id: ExternalMemberId) {
        dsl.deleteRollingPaperParticipant(field(name("external_member_id"), Long::class.java).eq(id.value))
        externalMemberJpaRepository.deleteById(id.value)
        externalMemberJpaRepository.flush()
    }
}
