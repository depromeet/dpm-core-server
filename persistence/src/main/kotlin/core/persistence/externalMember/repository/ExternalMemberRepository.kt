package core.persistence.externalMember.repository

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
import core.entity.externalMember.ExternalMemberEntity
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ExternalMemberRepository(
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

    override fun findByProviderAndExternalId(
        provider: OAuthProvider,
        externalId: String,
    ): ExternalMember? =
        externalMemberJpaRepository
            .findByProviderAndExternalId(provider.name, externalId)
            ?.toDomain()

    override fun softDelete(id: ExternalMemberId) {
        val entity = externalMemberJpaRepository.findByIdOrNull(id.value) ?: return
        val domain = entity.toDomain()
        domain.delete()
        externalMemberJpaRepository.save(ExternalMemberEntity.from(domain))
    }
}
