package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface RollingPaperJpaRepository : JpaRepository<RollingPaperEntity, Long> {
    fun existsBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): Boolean

    fun findByIdAndDeletedAtIsNull(id: Long): RollingPaperEntity?

    /**
     * 보낸 참여자가 쓴(숨김 `deleted_at IS NULL` 제외) 롤페의 **받는 회원 id** 를 중복 없이 조회한다.
     * 받는 참여자(rolling_paper_members)로 조인해 회원 id 를 꺼내며, 받는 참여자가 외부인이면(member_id NULL) 자연히 빠진다.
     * alreadyWritten(#770) 계산용.
     */
    @Query(
        """
        SELECT DISTINCT m.memberId FROM RollingPaperEntity rp, RollingPaperMemberEntity m
        WHERE rp.senderId = :senderParticipantId AND rp.deletedAt IS NULL
          AND rp.receiverId = m.id AND m.memberId IS NOT NULL
        """,
    )
    fun findWrittenReceiverMemberIds(
        @Param("senderParticipantId") senderParticipantId: Long,
    ): List<Long>

    fun findByReceiverIdAndCohortIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(
        receiverId: Long,
        cohortId: Long,
    ): List<RollingPaperEntity>

    fun findBySenderIdAndCohortIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(
        senderId: Long,
        cohortId: Long,
    ): List<RollingPaperEntity>

    fun countByReceiverIdAndCohortIdAndDeletedAtIsNull(
        receiverId: Long,
        cohortId: Long,
    ): Long

    fun countBySenderIdAndCohortIdAndDeletedAtIsNull(
        senderId: Long,
        cohortId: Long,
    ): Long

    fun countByReceiverIdAndCohortIdAndDeletedAtIsNullAndReadAtIsNull(
        receiverId: Long,
        cohortId: Long,
    ): Long
}
