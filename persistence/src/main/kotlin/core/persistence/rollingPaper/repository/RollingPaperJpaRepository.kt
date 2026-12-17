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
     * [senderParticipantId] 가 쓴(숨김 `deleted_at IS NULL` 제외) 글 중 [originIds] 를 답장 대상으로 가리키는 원본 id.
     * reply_to_id 는 nullable 이고 IN 이 NULL 을 걸러내므로, 답장이 아닌 글은 자연히 빠진다. 받은 목록 v2 의 hasReplied 계산용.
     */
    @Query(
        """
        SELECT DISTINCT rp.replyToId FROM RollingPaperEntity rp
        WHERE rp.senderId = :senderParticipantId AND rp.deletedAt IS NULL AND rp.replyToId IN :originIds
        """,
    )
    fun findRepliedOriginIds(
        @Param("senderParticipantId") senderParticipantId: Long,
        @Param("originIds") originIds: Collection<Long>,
    ): List<Long>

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

    /**
     * [senderMemberId] 가 같은 팀원([teamMemberIds])에게 쓴(숨김 deleted_at 제외) 글 중 가장 작은 롤페 id. 없으면 null.
     * sender_id/receiver_id 는 참여자 id 라 rolling_paper_members 로 조인해 회원 id 로 본다(팀 격려 트리거 판정용, #773).
     */
    @Query(
        """
        SELECT MIN(rp.id) FROM RollingPaperEntity rp, RollingPaperMemberEntity sm, RollingPaperMemberEntity rm
        WHERE rp.senderId = sm.id AND rp.receiverId = rm.id AND rp.deletedAt IS NULL AND rp.cohortId = :cohortId
          AND sm.memberId = :senderMemberId AND rm.memberId IN :teamMemberIds
        """,
    )
    fun findMinWrittenIdWithinTeam(
        @Param("senderMemberId") senderMemberId: Long,
        @Param("teamMemberIds") teamMemberIds: List<Long>,
        @Param("cohortId") cohortId: Long,
    ): Long?

    /** 같은 팀원([teamMemberIds]) 안에서 같은 팀원에게 쓴 회원 id 목록(중복 없음, 숨김 제외). 집계·발송 대상 계산용(#773). */
    @Query(
        """
        SELECT DISTINCT sm.memberId FROM RollingPaperEntity rp, RollingPaperMemberEntity sm, RollingPaperMemberEntity rm
        WHERE rp.senderId = sm.id AND rp.receiverId = rm.id AND rp.deletedAt IS NULL AND rp.cohortId = :cohortId
          AND sm.memberId IN :teamMemberIds AND rm.memberId IN :teamMemberIds
        """,
    )
    fun findTeamMembersWhoWroteWithinTeam(
        @Param("teamMemberIds") teamMemberIds: List<Long>,
        @Param("cohortId") cohortId: Long,
    ): List<Long>
}
