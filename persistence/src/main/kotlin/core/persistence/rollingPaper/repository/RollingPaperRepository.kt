package core.persistence.rollingPaper.repository

import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.entity.rollingPaper.RollingPaperEntity
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository

@Repository
class RollingPaperRepository(
    private val rollingPaperJpaRepository: RollingPaperJpaRepository,
) : RollingPaperPersistencePort {
    override fun save(rollingPaper: RollingPaper): RollingPaper =
        rollingPaperJpaRepository.save(RollingPaperEntity.from(rollingPaper)).toDomain()

    override fun existsBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): Boolean = rollingPaperJpaRepository.existsBySenderIdAndRequestKey(senderId, requestKey)

    override fun findByIdOrNull(id: Long): RollingPaper? =
        rollingPaperJpaRepository.findByIdAndDeletedAtIsNull(id)?.toDomain()

    override fun findLatestBetween(
        memberAId: Long,
        memberBId: Long,
    ): RollingPaper? =
        rollingPaperJpaRepository
            .findLatestBetween(memberAId, memberBId, PageRequest.of(0, 1))
            .firstOrNull()
            ?.toDomain()

    override fun findWrittenReceiverIds(senderId: Long): Set<Long> =
        rollingPaperJpaRepository.findWrittenReceiverIds(senderId).toSet()
}
