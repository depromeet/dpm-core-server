package core.persistence.rollingPaper.repository

import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.entity.rollingPaper.RollingPaperEntity
import org.springframework.stereotype.Repository

@Repository
class RollingPaperRepository(
    private val rollingPaperJpaRepository: RollingPaperJpaRepository,
) : RollingPaperPersistencePort {
    override fun save(rollingPaper: RollingPaper): RollingPaper =
        rollingPaperJpaRepository.save(RollingPaperEntity.from(rollingPaper)).toDomain()

    override fun existsBySenderIdAndRequestKey(
        senderParticipantId: Long,
        requestKey: String,
    ): Boolean = rollingPaperJpaRepository.existsBySenderIdAndRequestKey(senderParticipantId, requestKey)

    override fun findByIdOrNull(id: Long): RollingPaper? =
        rollingPaperJpaRepository.findByIdAndDeletedAtIsNull(id)?.toDomain()

    override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> =
        rollingPaperJpaRepository.findWrittenReceiverMemberIds(senderParticipantId).toSet()
}
