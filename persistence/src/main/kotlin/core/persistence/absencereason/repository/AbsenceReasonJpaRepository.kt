package core.persistence.absencereason.repository

import core.entity.absencereason.AbsenceReasonEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface AbsenceReasonJpaRepository : JpaRepository<AbsenceReasonEntity, Long> {
    fun findBySessionIdAndMemberId(
        sessionId: Long,
        memberId: Long,
    ): AbsenceReasonEntity?

    fun findAllBySessionId(sessionId: Long): List<AbsenceReasonEntity>

    fun findAllBySessionIdAndMemberIdInAndStatus(
        sessionId: Long,
        memberIds: Collection<Long>,
        status: String,
    ): List<AbsenceReasonEntity>

    @Query(
        """
        select r.memberId, count(r)
        from AbsenceReasonEntity r, SessionEntity s
        where s.id = r.sessionId and s.cohortId = :cohortId and s.deletedAt is null
          and r.memberId in :memberIds and r.status = 'APPROVED' and r.reviewOutcome = 'LATE_ALLOWANCE'
          and r.id <> :excludeId
        group by r.memberId
        """,
    )
    fun countLateAllowanceUsage(
        @Param("cohortId") cohortId: Long,
        @Param("memberIds") memberIds: Collection<Long>,
        @Param("excludeId") excludeId: Long,
    ): List<Array<Any>>

    @Query(
        """
        select r
        from AbsenceReasonEntity r, SessionEntity s
        where s.id = r.sessionId and s.cohortId = :cohortId and s.deletedAt is null
          and r.memberId = :memberId and r.status = 'APPROVED' and r.reviewOutcome = 'LIMIT_EXCEEDED_ABSENT'
        order by r.approvedAt asc, r.id asc
        """,
    )
    fun findLimitExceeded(
        @Param("cohortId") cohortId: Long,
        @Param("memberId") memberId: Long,
    ): List<AbsenceReasonEntity>
}
