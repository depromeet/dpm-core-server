package core.persistence.externalMember.repository

import core.entity.externalMember.ExternalMemberEntity
import org.springframework.data.jpa.repository.JpaRepository

interface ExternalMemberJpaRepository : JpaRepository<ExternalMemberEntity, Long> {
    fun findByProviderAndExternalId(
        provider: String,
        externalId: String,
    ): ExternalMemberEntity?
}
