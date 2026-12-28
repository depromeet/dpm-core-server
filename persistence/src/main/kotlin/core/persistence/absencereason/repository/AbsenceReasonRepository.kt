package core.persistence.absencereason.repository

import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.port.outbound.AbsenceReasonPersistencePort
import core.entity.absencereason.AbsenceReasonEntity
import org.springframework.stereotype.Repository

@Repository
class AbsenceReasonRepository(
    private val absenceReasonJpaRepository: AbsenceReasonJpaRepository,
) : AbsenceReasonPersistencePort {
    override fun save(absenceReason: AbsenceReason): AbsenceReason =
        absenceReasonJpaRepository.save(AbsenceReasonEntity.from(absenceReason)).toDomain()

    override fun findBySessionIdAndMemberId(
        sessionId: Long,
        memberId: Long,
    ): AbsenceReason? =
        absenceReasonJpaRepository
            .findBySessionIdAndMemberId(sessionId, memberId)
            ?.toDomain()

    override fun findAllBySessionId(sessionId: Long): List<AbsenceReason> =
        absenceReasonJpaRepository
            .findAllBySessionId(sessionId)
            .map { it.toDomain() }

    override fun findApproved(
        sessionId: Long,
        memberIds: Collection<Long>,
    ): List<AbsenceReason> {
        if (memberIds.isEmpty()) return emptyList()
        return absenceReasonJpaRepository
            .findAllBySessionIdAndMemberIdInAndStatus(sessionId, memberIds, AbsenceReasonStatus.APPROVED.name)
            .map { it.toDomain() }
    }

    override fun countLateAllowanceUsage(
        cohortId: Long,
        memberIds: Collection<Long>,
        excludeAbsenceReasonId: Long?,
    ): Map<Long, Int> {
        if (memberIds.isEmpty()) return emptyMap()
        return absenceReasonJpaRepository
            .countLateAllowanceUsage(cohortId, memberIds.distinct(), excludeAbsenceReasonId ?: NO_ID)
            .associate { (it[0] as Number).toLong() to (it[1] as Number).toInt() }
    }

    override fun findLimitExceeded(
        cohortId: Long,
        memberId: Long,
    ): List<AbsenceReason> = absenceReasonJpaRepository.findLimitExceeded(cohortId, memberId).map { it.toDomain() }

    override fun delete(absenceReason: AbsenceReason) {
        val id = absenceReason.id?.value ?: return
        absenceReasonJpaRepository.deleteById(id)
    }

    private companion object {
        /** 제외할 사유서가 없을 때 쓰는 존재하지 않는 id */
        const val NO_ID = 0L
    }
}
