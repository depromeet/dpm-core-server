package core.domain.absencereason.port.outbound

import core.domain.absencereason.aggregate.AbsenceReason

interface AbsenceReasonPersistencePort {
    fun save(absenceReason: AbsenceReason): AbsenceReason

    fun findBySessionIdAndMemberId(
        sessionId: Long,
        memberId: Long,
    ): AbsenceReason?

    fun findAllBySessionId(sessionId: Long): List<AbsenceReason>

    /** 한 세션의 수정 대상 중 승인된 사유서. */
    fun findApproved(
        sessionId: Long,
        memberIds: Collection<Long>,
    ): List<AbsenceReason>

    /**
     * 기수의 삭제되지 않은 세션에서 지각 인정 한도를 사용한 승인 수(member id -> 횟수). 사용하지 않은 회원은 키가 없다.
     * [excludeAbsenceReasonId] 는 다시 판정하는 사유서 자신을 뺄 때 쓴다.
     */
    fun countLateAllowanceUsage(
        cohortId: Long,
        memberIds: Collection<Long>,
        excludeAbsenceReasonId: Long? = null,
    ): Map<Long, Int>

    /** 기수의 삭제되지 않은 세션에서 지각 인정 한도 초과로 결석 처리된 승인 사유서, 승인 순서대로. */
    fun findLimitExceeded(
        cohortId: Long,
        memberId: Long,
    ): List<AbsenceReason>

    fun delete(absenceReason: AbsenceReason)
}
