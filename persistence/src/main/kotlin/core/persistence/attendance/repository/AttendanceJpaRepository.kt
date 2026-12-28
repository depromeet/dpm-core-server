package core.persistence.attendance.repository

import core.entity.attendance.AttendanceEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

interface AttendanceJpaRepository : JpaRepository<AttendanceEntity, Long> {
    /** 살아 있는 기록이 둘 이상이면 명단·집계와 같이 가장 최근 기록(attendance_id 최대)을 고른다. */
    fun findFirstBySessionIdAndMemberIdAndDeletedAtIsNullOrderByIdDesc(
        sessionId: Long,
        memberId: Long,
    ): AttendanceEntity?

    fun findAllBySessionIdAndDeletedAtIsNull(sessionId: Long): List<AttendanceEntity>

    // 아래 갱신은 모두 조건부 단일 UPDATE 라 다른 쓰기가 먼저 반영한 값을 덮어쓰지 않는다.

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a set a.status = :status, a.attendedAt = :attendedAt, " +
            "a.lateParticipatedAt = :lateParticipatedAt, a.autoAbsentAt = null " +
            "where a.id = :attendanceId " +
            "and a.deletedAt is null " +
            "and a.attendedAt is null " +
            "and a.updatedAt is null " +
            "and (a.status = 'PENDING' or (a.status = 'ABSENT' and a.autoAbsentAt is not null))",
    )
    fun recordAttendanceIfAllowed(
        @Param("attendanceId") attendanceId: Long,
        @Param("status") status: String,
        @Param("attendedAt") attendedAt: Instant,
        @Param("lateParticipatedAt") lateParticipatedAt: Instant?,
    ): Int

    /**
     * 운영진 변경. 운영진이 정한 상태라 출석 인증 시각과 자동 결석 표지를 지운다.
     * 조퇴가 포함된 상태와 상태가 그대로인 재전송은 인증 시각을 남긴다(이후 조퇴를 합칠 때 쓴다).
     * attendedAt 은 바뀌기 전 status 와 비교해야 하므로 status 보다 먼저 대입한다(MySQL 은 SET 을 왼쪽부터 적용).
     * 마감 뒤 참여 기록은 [keepLateParticipation] 일 때만 남긴다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a " +
            "set a.attendedAt = case when :status in ('EARLY_LEAVE', 'LATE_AND_EARLY_LEAVE') or a.status = :status " +
            "then a.attendedAt else null end, " +
            "a.status = :status, " +
            "a.lateParticipatedAt = case when :keepLateParticipation = true then a.lateParticipatedAt else null end, " +
            "a.updatedAt = :updatedAt, a.autoAbsentAt = null " +
            "where a.sessionId = :sessionId " +
            "and a.memberId in :memberIds " +
            "and a.deletedAt is null",
    )
    fun updateStatusByAdmin(
        @Param("sessionId") sessionId: Long,
        @Param("memberIds") memberIds: Collection<Long>,
        @Param("status") status: String,
        @Param("updatedAt") updatedAt: Instant?,
        @Param("keepLateParticipation") keepLateParticipation: Boolean,
    ): Int

    @Query(
        "select count(distinct a.memberId) from AttendanceEntity a " +
            "where a.sessionId = :sessionId " +
            "and a.memberId in :memberIds " +
            "and a.deletedAt is null",
    )
    fun countActiveMembers(
        @Param("sessionId") sessionId: Long,
        @Param("memberIds") memberIds: Collection<Long>,
    ): Long

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a set a.status = :newStatus, a.autoAbsentAt = null, " +
            "a.lateParticipatedAt = case when :expectedStatus in ('PRESENT', 'LATE') and :newStatus = 'ABSENT' " +
            "then a.attendedAt else a.lateParticipatedAt end " +
            "where a.id = :attendanceId " +
            "and a.status = :expectedStatus " +
            "and a.attendedAt is not null " +
            "and a.updatedAt is null " +
            "and a.deletedAt is null",
    )
    fun updateStatusByPolicy(
        @Param("attendanceId") attendanceId: Long,
        @Param("expectedStatus") expectedStatus: String,
        @Param("newStatus") newStatus: String,
    ): Int

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a set a.status = 'PENDING', a.autoAbsentAt = null " +
            "where a.id = :attendanceId " +
            "and a.status = 'ABSENT' " +
            "and a.autoAbsentAt is not null " +
            "and a.attendedAt is null " +
            "and a.updatedAt is null " +
            "and a.deletedAt is null",
    )
    fun reopenAutoAbsence(
        @Param("attendanceId") attendanceId: Long,
    ): Int

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a set a.status = 'ABSENT', a.autoAbsentAt = :autoAbsentAt " +
            "where a.sessionId = :sessionId " +
            "and a.status = 'PENDING' " +
            "and a.deletedAt is null",
    )
    fun markAutoAbsence(
        @Param("sessionId") sessionId: Long,
        @Param("autoAbsentAt") autoAbsentAt: Instant,
    ): Int

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        "update AttendanceEntity a set a.deletedAt = :deletedAt " +
            "where a.sessionId = :sessionId " +
            "and a.deletedAt is null",
    )
    fun softDeleteAllBySessionId(
        @Param("sessionId") sessionId: Long,
        @Param("deletedAt") deletedAt: Instant,
    ): Int
}
