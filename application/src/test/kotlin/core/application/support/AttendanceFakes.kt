package core.application.support

import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.inbound.query.GetDetailAttendanceBySessionQuery
import core.domain.attendance.port.inbound.query.GetMyAttendanceBySessionQuery
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.attendance.port.outbound.query.MemberAttendanceQueryModel
import core.domain.attendance.port.outbound.query.MemberDetailAttendanceQueryModel
import core.domain.attendance.port.outbound.query.MemberSessionAttendanceQueryModel
import core.domain.attendance.port.outbound.query.MyDetailAttendanceQueryModel
import core.domain.attendance.port.outbound.query.SessionDetailAttendanceQueryModel
import core.domain.attendance.port.outbound.query.SessionRosterQueryModel
import core.domain.attendance.vo.AttendanceId
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.port.outbound.query.CohortTeamQueryModel
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.SentSessionNotification
import core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase
import core.domain.session.aggregate.Session
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.SessionId
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/** JPQL 조건부 UPDATE 와 같은 조건을 흉내 낸다. SQL 과 잠금 동작은 MySQL 통합 테스트에서 검증한다. */
class FakeAttendancePersistencePort : AttendancePersistencePort {
    data class Row(
        val id: Long,
        val sessionId: Long,
        val memberId: Long,
        var status: AttendanceStatus,
        var attendedAt: Instant? = null,
        var updatedAt: Instant? = null,
        var deletedAt: Instant? = null,
        var autoAbsentAt: Instant? = null,
        var lateParticipatedAt: Instant? = null,
    ) {
        fun toDomain(): Attendance =
            Attendance(
                id = AttendanceId(id),
                sessionId = SessionId(sessionId),
                memberId = MemberId(memberId),
                status = status,
                attendedAt = attendedAt,
                updatedAt = updatedAt,
                deletedAt = deletedAt,
                autoAbsentAt = autoAbsentAt,
                lateParticipatedAt = lateParticipatedAt,
            )
    }

    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, Row>()

    @Synchronized
    fun insert(
        sessionId: Long,
        memberId: Long,
        status: AttendanceStatus = AttendanceStatus.PENDING,
        attendedAt: Instant? = null,
        updatedAt: Instant? = null,
        deletedAt: Instant? = null,
        autoAbsentAt: Instant? = null,
        lateParticipatedAt: Instant? = null,
    ): Long {
        val id = sequence.incrementAndGet()
        rows[id] =
            Row(id, sessionId, memberId, status, attendedAt, updatedAt, deletedAt, autoAbsentAt, lateParticipatedAt)
        return id
    }

    @Synchronized
    fun row(id: Long): Row = rows.getValue(id).copy()

    @Synchronized
    fun rowOf(
        sessionId: Long,
        memberId: Long,
    ): Row = rows.values.first { it.sessionId == sessionId && it.memberId == memberId }.copy()

    @Synchronized
    override fun findAttendanceBy(
        sessionId: Long,
        memberId: Long,
    ): Attendance? =
        rows.values
            .filter { it.sessionId == sessionId && it.memberId == memberId && it.deletedAt == null }
            .maxByOrNull { it.id }
            ?.toDomain()

    @Synchronized
    override fun save(attendance: Attendance) {
        val id = attendance.id?.value ?: sequence.incrementAndGet()
        rows[id] =
            Row(
                id = id,
                sessionId = attendance.sessionId.value,
                memberId = attendance.memberId.value,
                status = attendance.status,
                attendedAt = attendance.attendedAt,
                updatedAt = attendance.updatedAt,
                deletedAt = attendance.deletedAt,
                autoAbsentAt = attendance.autoAbsentAt,
                lateParticipatedAt = attendance.lateParticipatedAt,
            )
    }

    @Synchronized
    override fun saveInBatch(attendances: List<Attendance>) {
        attendances.forEach {
            insert(
                it.sessionId.value,
                it.memberId.value,
                it.status,
                it.attendedAt,
                it.updatedAt,
                it.deletedAt,
                it.autoAbsentAt,
                it.lateParticipatedAt,
            )
        }
    }

    @Synchronized
    fun all(): List<Row> = rows.values.map { it.copy() }

    @Synchronized
    override fun findAllBySessionId(sessionId: Long): List<Attendance> =
        rows.values.filter { it.sessionId == sessionId && it.deletedAt == null }.map { it.toDomain() }

    @Synchronized
    override fun findLatestStatuses(
        sessionId: Long,
        memberIds: Collection<Long>,
    ): Map<Long, AttendanceStatus> =
        memberIds
            .mapNotNull { memberId -> findAttendanceBy(sessionId, memberId)?.let { memberId to it.status } }
            .toMap()

    @Synchronized
    override fun recordAttendanceIfAllowed(
        attendanceId: Long,
        status: AttendanceStatus,
        attendedAt: Instant,
    ): Boolean {
        val row = rows[attendanceId] ?: return false
        val allowed =
            row.deletedAt == null &&
                row.attendedAt == null &&
                row.updatedAt == null &&
                (
                    row.status == AttendanceStatus.PENDING ||
                        (row.status == AttendanceStatus.ABSENT && row.autoAbsentAt != null)
                )
        if (!allowed) return false
        row.status = status
        row.attendedAt = attendedAt
        row.lateParticipatedAt = attendedAt.takeIf { status == AttendanceStatus.ABSENT }
        row.autoAbsentAt = null
        return true
    }

    @Synchronized
    override fun updateStatusByAdmin(
        sessionId: Long,
        memberIds: List<Long>,
        status: AttendanceStatus,
        updatedAt: Instant?,
        keepLateParticipation: Boolean,
    ): Int {
        val targets =
            rows.values.filter { it.sessionId == sessionId && it.memberId in memberIds && it.deletedAt == null }
        targets.forEach {
            if (!keepLateParticipation) it.lateParticipatedAt = null
            if (status !in AttendanceStatus.EARLY_LEAVE_STATUSES && it.status != status) it.attendedAt = null
            it.status = status
            it.updatedAt = updatedAt
            it.autoAbsentAt = null
        }
        return targets.size
    }

    @Synchronized
    override fun countActiveAttendances(
        sessionId: Long,
        memberIds: List<Long>,
    ): Int =
        rows.values
            .filter { it.sessionId == sessionId && it.memberId in memberIds && it.deletedAt == null }
            .map { it.memberId }
            .distinct()
            .size

    @Synchronized
    override fun updateStatusByPolicy(
        attendanceId: Long,
        expectedStatus: AttendanceStatus,
        newStatus: AttendanceStatus,
    ): Boolean {
        val row = rows[attendanceId] ?: return false
        val allowed =
            row.status == expectedStatus && row.attendedAt != null && row.updatedAt == null && row.deletedAt == null
        if (!allowed) return false
        val attendance = row.toDomain()
        attendance.applyPolicyStatus(newStatus)
        row.status = attendance.status
        row.autoAbsentAt = attendance.autoAbsentAt
        row.lateParticipatedAt = attendance.lateParticipatedAt
        return true
    }

    @Synchronized
    override fun reopenAutoAbsence(attendanceId: Long): Boolean {
        val row = rows[attendanceId] ?: return false
        val allowed =
            row.status == AttendanceStatus.ABSENT &&
                row.autoAbsentAt != null &&
                row.attendedAt == null &&
                row.updatedAt == null &&
                row.deletedAt == null
        if (!allowed) return false
        row.status = AttendanceStatus.PENDING
        row.autoAbsentAt = null
        return true
    }

    @Synchronized
    override fun markAutoAbsence(
        sessionId: Long,
        autoAbsentAt: Instant,
    ): Int {
        val targets =
            rows.values.filter {
                it.sessionId == sessionId &&
                    it.status == AttendanceStatus.PENDING &&
                    it.deletedAt == null
            }
        targets.forEach {
            it.status = AttendanceStatus.ABSENT
            it.autoAbsentAt = autoAbsentAt
        }
        return targets.size
    }

    @Synchronized
    override fun softDeleteAllBySessionId(
        sessionId: Long,
        deletedAt: Instant,
    ): Int {
        val targets = rows.values.filter { it.sessionId == sessionId && it.deletedAt == null }
        targets.forEach { it.deletedAt = deletedAt }
        return targets.size
    }

    @Synchronized
    fun hasAutoAbsenceTarget(sessionId: Long): Boolean =
        rows.values.any {
            it.sessionId == sessionId &&
                it.status == AttendanceStatus.PENDING &&
                it.deletedAt == null
        }

    /** 사람별 SQL 은 MySQL 통합 테스트에서 검증한다. 여기서는 cohortId 별로 미리 넣은 (정렬된) 결과에 팀 필터만 적용한다. */
    val memberAttendances = mutableMapOf<Long, List<MemberAttendanceQueryModel>>()

    /** (memberId, cohortId) 별 사람별 상세 집계와 세션 기록 */
    val memberDetails = mutableMapOf<Pair<Long, Long>, MemberDetailAttendanceQueryModel>()
    val memberSessions = mutableMapOf<Pair<Long, Long>, List<MemberSessionAttendanceQueryModel>>()

    override fun findMemberAttendances(
        cohortId: Long,
        teamNumbers: List<Int>,
    ): List<MemberAttendanceQueryModel> =
        memberAttendances[cohortId]
            .orEmpty()
            .filter { teamNumbers.isEmpty() || it.teamNumber.value in teamNumbers }

    override fun countCohortMembers(cohortId: Long): Int = memberAttendances[cohortId].orEmpty().size

    /** 명단 SQL 은 MySQL 통합 테스트에서 검증한다. 여기서는 (sessionId, cohortId) 로 미리 넣은 결과를 돌려준다. */
    val rosters = mutableMapOf<Pair<Long, Long>, List<SessionRosterQueryModel>>()

    /** (memberId, cohortId) 별 팀 번호 */
    val cohortTeamNumbers = mutableMapOf<Pair<Long, Long>, Int>()

    override fun findSessionRoster(
        sessionId: Long,
        cohortId: Long,
    ): List<SessionRosterQueryModel> = rosters[sessionId to cohortId].orEmpty()

    override fun findTeamNumberInCohort(
        memberId: Long,
        cohortId: Long,
    ): Int? = cohortTeamNumbers[memberId to cohortId]

    override fun findDetailAttendanceBySession(
        query: GetDetailAttendanceBySessionQuery,
    ): SessionDetailAttendanceQueryModel? = throw UnsupportedOperationException()

    override fun findDetailMemberAttendance(
        memberId: Long,
        cohortId: Long,
    ): MemberDetailAttendanceQueryModel? = memberDetails[memberId to cohortId]

    override fun findMemberSessionAttendances(
        memberId: Long,
        cohortId: Long,
    ): List<MemberSessionAttendanceQueryModel> = memberSessions[memberId to cohortId].orEmpty()

    val mySessionAttendances = mutableMapOf<GetMyAttendanceBySessionQuery, MyDetailAttendanceQueryModel>()

    override fun findMyDetailAttendanceBySession(query: GetMyAttendanceBySessionQuery): MyDetailAttendanceQueryModel? =
        mySessionAttendances[query]
}

/** 세션 저장소 가짜 구현. 조회마다 사본을 돌려줘 저장하지 않은 변경이 새지 않도록 한다. */
class FakeSessionPersistencePort(
    private val attendances: FakeAttendancePersistencePort,
) : SessionPersistencePort {
    private val sequence = AtomicLong(0)
    private val sessions = linkedMapOf<Long, Session>()

    @Synchronized
    fun stored(sessionId: Long): Session = copyOf(sessions.getValue(sessionId))

    @Synchronized
    fun all(): List<Session> = sessions.values.map { copyOf(it) }

    @Synchronized
    override fun save(session: Session): Session {
        val id = session.id?.value ?: sequence.incrementAndGet()
        val saved = copyOf(session, SessionId(id))
        sessions[id] = saved
        return copyOf(saved)
    }

    @Synchronized
    override fun findNextSessionBy(
        cohortId: Long,
        startOfToday: Instant,
    ): Session? =
        sessions.values
            .filter {
                it.deletedAt == null &&
                    it.cohortId.value == cohortId &&
                    !it.date.isBefore(startOfToday)
            }.minByOrNull { it.date }
            ?.let { copyOf(it) }

    @Synchronized
    override fun findAllCohortSessions(cohortId: Long): List<Session> =
        sessions.values
            .filter { it.cohortId.value == cohortId && it.deletedAt == null }
            .sortedWith(compareBy({ it.week }, { it.date }, { it.id!!.value }))
            .map { copyOf(it) }

    @Synchronized
    override fun existsByCohortIdAndDateRange(
        cohortId: Long,
        rangeStartInclusive: Instant,
        rangeEndExclusive: Instant,
        excludeSessionId: Long?,
    ): Boolean =
        sessions.values.any {
            it.deletedAt == null &&
                it.cohortId.value == cohortId &&
                !it.date.isBefore(rangeStartInclusive) &&
                it.date.isBefore(rangeEndExclusive) &&
                (excludeSessionId == null || it.id?.value != excludeSessionId)
        }

    @Synchronized
    override fun findSessionById(sessionId: Long): Session? =
        sessions[sessionId]?.takeIf { it.deletedAt == null }?.let { copyOf(it) }

    @Synchronized
    override fun findSessionByIdForUpdate(sessionId: Long): Session? = findSessionById(sessionId)

    @Synchronized
    override fun findSessionByIdForShare(sessionId: Long): Session? = findSessionById(sessionId)

    override fun findSessionsWithAttendanceStartTimeBetween(
        cohortId: CohortId,
        startTime: Instant,
        endTime: Instant,
    ): List<Session> = throw UnsupportedOperationException()

    @Synchronized
    override fun findSessionIdsToAutoClose(
        cohortId: CohortId,
        absentStartTo: Instant,
    ): List<SessionId> =
        sessions.values
            .filter { it.cohortId == cohortId }
            .filter { it.deletedAt == null && !it.attendancePolicy.absentStart.isAfter(absentStartTo) }
            .filter { attendances.hasAutoAbsenceTarget(it.id!!.value) }
            .sortedWith(compareBy({ it.attendancePolicy.absentStart }, { it.id!!.value }))
            .map { it.id!! }

    private fun copyOf(
        session: Session,
        id: SessionId? = session.id,
    ): Session =
        Session(
            id = id,
            cohortId = session.cohortId,
            date = session.date,
            week = session.week,
            attachments = session.getAttachments().toMutableList(),
            place = session.place,
            eventName = session.eventName,
            isOnline = session.isOnline,
            attendancePolicy = session.attendancePolicy.copy(),
            deletedAt = session.deletedAt,
        )
}

class FakeCohortPersistencePort : CohortPersistencePort {
    private val sequence = AtomicLong(0)
    private val cohorts = linkedMapOf<Long, Cohort>()

    @Synchronized
    override fun findAll(): List<Cohort> = cohorts.values.toList()

    @Synchronized
    override fun findById(cohortId: CohortId): Cohort? = cohorts[cohortId.value]

    @Synchronized
    override fun findByValue(value: String): Cohort? = cohorts.values.firstOrNull { it.value == value }

    @Synchronized
    override fun save(cohort: Cohort): Cohort {
        val id = cohort.id?.value ?: sequence.incrementAndGet()
        val saved =
            Cohort(
                id = CohortId(id),
                value = cohort.value,
                isActive = cohort.isActive,
                activatedAt = cohort.activatedAt,
                createdAt = cohort.createdAt ?: 0L,
                updatedAt = 0L,
            )
        cohorts[id] = saved
        return saved
    }

    @Synchronized
    override fun deleteById(cohortId: CohortId) {
        cohorts.remove(cohortId.value)
    }

    @Synchronized
    override fun rename(
        cohortId: CohortId,
        value: String,
    ): Cohort {
        val c = cohorts.getValue(cohortId.value)
        return save(Cohort(c.id, value, c.isActive, c.activatedAt, c.createdAt, c.updatedAt))
    }

    @Synchronized
    override fun existsByValue(value: String): Boolean = cohorts.values.any { it.value == value }

    override fun hasAnyReference(cohortId: CohortId): Boolean = false

    @Synchronized
    override fun findActive(): Cohort? = cohorts.values.firstOrNull { it.isActive }

    /** 기수 ID 별 팀. 정렬 SQL 은 MySQL 통합 테스트에서 검증한다 */
    val teams = mutableMapOf<Long, List<CohortTeamQueryModel>>()

    override fun findTeamsByCohortId(cohortId: CohortId): List<CohortTeamQueryModel> = teams[cohortId.value].orEmpty()

    @Synchronized
    override fun deactivateAll() {
        cohorts.replaceAll { _, c -> Cohort(c.id, c.value, false, c.activatedAt, c.createdAt, c.updatedAt) }
    }

    @Synchronized
    override fun activate(cohortId: CohortId) {
        deactivateAll()
        val c = cohorts.getValue(cohortId.value)
        cohorts[cohortId.value] = Cohort(c.id, c.value, true, Instant.EPOCH, c.createdAt, c.updatedAt)
    }
}

class RecordingSentSessionNotificationCommandUseCase : SentSessionNotificationCommandUseCase {
    val saved = mutableListOf<SentSessionNotification>()

    override fun updateSentAt(sentSessionNotification: SentSessionNotification): SentSessionNotification =
        sentSessionNotification

    override fun save(sentSessionNotification: SentSessionNotification): SentSessionNotification {
        saved += sentSessionNotification
        return sentSessionNotification
    }
}
