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

    override fun findRepliedOriginIds(
        senderParticipantId: Long,
        originIds: Set<Long>,
    ): Set<Long> =
        if (originIds.isEmpty()) {
            emptySet()
        } else {
            rollingPaperJpaRepository.findRepliedOriginIds(senderParticipantId, originIds).toSet()
        }

    override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> =
        rollingPaperJpaRepository.findWrittenReceiverMemberIds(senderParticipantId).toSet()

    override fun findReceived(
        receiverParticipantId: Long,
        cohortId: Long,
    ): List<RollingPaper> =
        rollingPaperJpaRepository
            .findByReceiverIdAndCohortIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(receiverParticipantId, cohortId)
            .map { it.toDomain() }

    override fun findSent(
        senderParticipantId: Long,
        cohortId: Long,
    ): List<RollingPaper> =
        rollingPaperJpaRepository
            .findBySenderIdAndCohortIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(senderParticipantId, cohortId)
            .map { it.toDomain() }

    override fun countReceived(
        receiverParticipantId: Long,
        cohortId: Long,
    ): Int =
        rollingPaperJpaRepository
            .countByReceiverIdAndCohortIdAndDeletedAtIsNull(receiverParticipantId, cohortId)
            .toInt()

    override fun countSent(
        senderParticipantId: Long,
        cohortId: Long,
    ): Int =
        rollingPaperJpaRepository
            .countBySenderIdAndCohortIdAndDeletedAtIsNull(senderParticipantId, cohortId)
            .toInt()

    override fun countNewReceived(
        receiverParticipantId: Long,
        cohortId: Long,
    ): Int =
        rollingPaperJpaRepository
            .countByReceiverIdAndCohortIdAndDeletedAtIsNullAndReadAtIsNull(receiverParticipantId, cohortId)
            .toInt()
}
