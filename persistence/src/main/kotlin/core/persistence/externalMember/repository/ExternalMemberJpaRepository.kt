package core.persistence.externalMember.repository

import core.entity.externalMember.ExternalMemberEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock

interface ExternalMemberJpaRepository : JpaRepository<ExternalMemberEntity, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findLockedById(id: Long): ExternalMemberEntity?

    @Lock(LockModeType.PESSIMISTIC_READ)
    fun findSharedById(id: Long): ExternalMemberEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findLockedByProviderAndExternalId(
        provider: String,
        externalId: String,
    ): ExternalMemberEntity?
}
