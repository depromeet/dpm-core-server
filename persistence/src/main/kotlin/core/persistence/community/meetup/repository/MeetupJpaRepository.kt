package core.persistence.community.meetup.repository

import core.entity.community.meetup.MeetupEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface MeetupJpaRepository : JpaRepository<MeetupEntity, Long> {
    fun findByIdAndDeletedAtIsNull(id: Long): MeetupEntity?

    fun findAllByIdInAndDeletedAtIsNull(ids: Collection<Long>): List<MeetupEntity>

    /** 참여 정원 체크·갱신 경로에서 쓰는 X-lock 조회. @Transactional 안에서만 유효. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MeetupEntity m WHERE m.id = :id AND m.deletedAt IS NULL")
    fun findByIdAndDeletedAtIsNullForUpdate(
        @Param("id") id: Long,
    ): MeetupEntity?

    /** 리마인더 발송 플래그 조건부 UPDATE. 영향 행 수를 반환해 다중 노드 중복 발송을 걸러낸다. */
    @Modifying
    @Query(
        """
        UPDATE MeetupEntity m
           SET m.reminderSentAt = :now
         WHERE m.id = :id
           AND m.reminderSentAt IS NULL
        """,
    )
    fun markReminderSentIfNull(
        @Param("id") id: Long,
        @Param("now") now: LocalDateTime,
    ): Int

    /** 메인 목록: deletedAt IS NULL AND status IN :statuses [AND category = :category]. 정렬 meet_at ASC. */
    @Query(
        """
        SELECT m FROM MeetupEntity m
        WHERE m.deletedAt IS NULL
          AND m.status IN :statuses
          AND (:category IS NULL OR m.category = :category)
        ORDER BY m.meetAt ASC, m.id ASC
        """,
    )
    fun findActive(
        @Param("category") category: String?,
        @Param("statuses") statuses: Collection<String>,
    ): List<MeetupEntity>

    /**
     * 내 모임 — 개설한 모임 ∪ 활성 참여자인 모임. includeHosted/Joined 플래그로 필터.
     */
    @Query(
        """
        SELECT DISTINCT m FROM MeetupEntity m
        LEFT JOIN core.entity.community.meetup.MeetupParticipantEntity p
            ON p.meetupId = m.id AND p.memberId = :memberId AND p.canceledAt IS NULL
        WHERE m.deletedAt IS NULL
          AND m.status IN :statuses
          AND (
               (:includeHosted = TRUE AND m.hostMemberId = :memberId)
            OR (:includeJoined = TRUE AND p.id IS NOT NULL AND m.hostMemberId <> :memberId)
          )
        ORDER BY m.meetAt ASC, m.id ASC
        """,
    )
    fun findMyMeetups(
        @Param("memberId") memberId: Long,
        @Param("includeHosted") includeHosted: Boolean,
        @Param("includeJoined") includeJoined: Boolean,
        @Param("statuses") statuses: Collection<String>,
    ): List<MeetupEntity>

    @Query(
        """
        SELECT COUNT(DISTINCT m.id) FROM MeetupEntity m
        LEFT JOIN core.entity.community.meetup.MeetupParticipantEntity p
            ON p.meetupId = m.id AND p.memberId = :memberId AND p.canceledAt IS NULL
        WHERE m.deletedAt IS NULL
          AND m.status IN :statuses
          AND (m.hostMemberId = :memberId OR p.id IS NOT NULL)
        """,
    )
    fun countMyMeetups(
        @Param("memberId") memberId: Long,
        @Param("statuses") statuses: Collection<String>,
    ): Long

    @Query(
        """
        SELECT m FROM MeetupEntity m
        WHERE m.deletedAt IS NULL
          AND m.status IN :statuses
          AND m.meetAt <= :now
        """,
    )
    fun findDueForClose(
        @Param("now") now: LocalDateTime,
        @Param("statuses") statuses: Collection<String>,
    ): List<MeetupEntity>

    @Query(
        """
        SELECT m FROM MeetupEntity m
        WHERE m.deletedAt IS NULL
          AND m.status IN :statuses
          AND m.meetAt >= :from
          AND m.meetAt <= :to
          AND m.reminderSentAt IS NULL
        """,
    )
    fun findDueForReminder(
        @Param("from") from: LocalDateTime,
        @Param("to") to: LocalDateTime,
        @Param("statuses") statuses: Collection<String>,
    ): List<MeetupEntity>
}
