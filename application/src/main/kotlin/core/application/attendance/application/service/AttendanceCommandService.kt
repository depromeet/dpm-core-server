package core.application.attendance.application.service

import core.application.attendance.application.exception.AttendanceExceptionCode
import core.application.attendance.application.exception.AttendanceNotFoundException
import core.application.attendance.application.exception.OrganizerCannotRecordAttendanceException
import core.application.common.exception.BusinessException
import core.application.member.application.service.TrackMemberBadges
import core.application.member.application.service.access.MemberAccessService
import core.application.session.application.exception.AttendanceAlreadyDecidedException
import core.application.session.application.exception.AttendanceClosedException
import core.application.session.application.exception.CheckedAttendanceException
import core.application.session.application.exception.SessionNotFoundException
import core.application.session.application.exception.TooEarlyAttendanceException
import core.application.session.application.validator.SessionValidator
import core.domain.absencereason.port.outbound.AbsenceReasonPersistencePort
import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.inbound.command.AttendanceCreateCommand
import core.domain.attendance.port.inbound.command.AttendanceRecordCommand
import core.domain.attendance.port.inbound.command.AttendanceStatusUpdateCommand
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.attendance.vo.AttendanceResult
import core.domain.attendance.vo.RecordedAttendance
import core.domain.cohort.vo.CohortId
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.session.aggregate.Session
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.SessionId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 잠금 순서는 세션 행 -> 출석 행이다. 인증과 자동 결석은 세션 공유 잠금으로 서로 동시에 진행하고
 * (둘 다 출석 행을 단일 UPDATE 로만 잠가 교착이 없다), 운영진 변경/시각 변경/삭제는 세션 쓰기 잠금으로 직렬화한다.
 * 출석 행은 조건부 UPDATE 로만 바꾼다. 자동 결석만 autoAbsentAt 표지를 남기고 인증/운영진 변경/재개는 표지를 지운다.
 */
@Service
@Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
class AttendanceCommandService(
    private val attendancePersistencePort: AttendancePersistencePort,
    private val sessionPersistencePort: SessionPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val memberAccessService: MemberAccessService,
    private val sessionValidator: SessionValidator,
    private val clock: Clock,
    private val absenceReasonPersistencePort: AbsenceReasonPersistencePort,
) {
    /**
     * 마감 전에 접수된 요청은 자동 결석이 먼저 저장됐어도 정상 판정으로 저장한다.
     * 늦은 참여를 재시도하면 최초 등록 시각을 반환한다.
     * 운영진(ORGANIZER/CORE/MASTER)은 웹 출석 인증을 할 수 없다.
     */
    @TrackMemberBadges
    fun attendSession(command: AttendanceRecordCommand): RecordedAttendance {
        if (memberAccessService.isAdmin(command.memberId)) {
            throw OrganizerCannotRecordAttendanceException()
        }

        val session =
            sessionPersistencePort.findSessionByIdForShare(command.sessionId.value)
                ?: throw SessionNotFoundException()

        val attendance =
            attendancePersistencePort
                .findAttendanceBy(command.sessionId.value, command.memberId.value)
                ?: throw AttendanceNotFoundException()

        if (attendance.isAlreadyUpdated()) throw AttendanceAlreadyDecidedException()
        if (!attendance.canRecordAttendance()) {
            val lateParticipatedAt = attendance.registeredAbsenceTime()
            if (lateParticipatedAt != null && session.isLateParticipationOpenAt(command.attendedAt)) {
                sessionValidator.validateInputCode(session, command.attendanceCode)
                return RecordedAttendance(AttendanceStatus.ABSENT, lateParticipatedAt)
            }
            throw CheckedAttendanceException()
        }

        sessionValidator.validateInputCode(session, command.attendanceCode)

        val status =
            when (val result = session.attend(command.attendedAt)) {
                AttendanceResult.TooEarly -> throw TooEarlyAttendanceException()
                AttendanceResult.Closed -> throw AttendanceClosedException()
                is AttendanceResult.Success -> result.status
            }

        val attendanceId = attendance.id?.value ?: throw AttendanceNotFoundException()
        // MySQL TIMESTAMP(6)에 저장되는 최초 시각을 재시도 응답에서도 그대로 반환한다.
        val attendedAt =
            if (status == AttendanceStatus.ABSENT) {
                command.attendedAt.truncatedTo(
                    ChronoUnit.MICROS,
                )
            } else {
                command.attendedAt
            }
        if (attendancePersistencePort.recordAttendanceIfAllowed(attendanceId, status, attendedAt)) {
            return RecordedAttendance(status, attendedAt)
        }
        if (status == AttendanceStatus.ABSENT) {
            val firstRegistration =
                attendancePersistencePort.findAttendanceBy(
                    command.sessionId.value,
                    command.memberId.value,
                )?.registeredAbsenceTime()
            if (firstRegistration != null) {
                return RecordedAttendance(AttendanceStatus.ABSENT, firstRegistration)
            }
        }
        throw CheckedAttendanceException()
    }

    /** 운영진 변경. 출석 인증 시각(attendedAt)은 지우고, 조퇴가 포함된 상태로 바꿀 때만 남긴다. */
    @TrackMemberBadges
    fun updateAttendanceStatus(command: AttendanceStatusUpdateCommand) {
        sessionPersistencePort.findSessionByIdForUpdate(command.sessionId.value)
            ?: throw SessionNotFoundException()

        val memberIds = listOf(command.memberId.value)
        ensureCompatibleWithApprovedReason(command.sessionId, memberIds, command.attendanceStatus)
        if (!command.correction) ensureKeepsLateAndEarlyLeave(command.sessionId, memberIds, command.attendanceStatus)
        setAttendanceStatus(command.sessionId, command.memberId, command.attendanceStatus, clock.instant())
    }

    /** 대상 중 하나라도 출석 기록이 없으면 아무것도 바꾸지 않는다. */
    @TrackMemberBadges
    fun updateAttendanceStatusBulk(
        sessionId: SessionId,
        attendanceStatus: AttendanceStatus,
        memberIds: List<MemberId>,
        correction: Boolean = false,
    ) {
        sessionPersistencePort.findSessionByIdForUpdate(sessionId.value)
            ?: throw SessionNotFoundException()

        val targetMemberIds = memberIds.map { it.value }.distinct().sorted()
        if (targetMemberIds.isEmpty()) return

        ensureCompatibleWithApprovedReason(sessionId, targetMemberIds, attendanceStatus)
        if (!correction) ensureKeepsLateAndEarlyLeave(sessionId, targetMemberIds, attendanceStatus)
        val existingCount = attendancePersistencePort.countActiveAttendances(sessionId.value, targetMemberIds)
        if (existingCount != targetMemberIds.size) throw AttendanceNotFoundException()

        attendancePersistencePort.updateStatusByAdmin(
            sessionId = sessionId.value,
            memberIds = targetMemberIds,
            status = attendanceStatus,
            updatedAt = clock.instant(),
        )
    }

    /**
     * 세션 쓰기 잠금 아래에서 검사한다. 대상 중 승인된 사유서가 반영한 출석과 다른 상태로 바꾸는 요청이 있으면 전체를 거절한다.
     * 지각 인정으로 승인된 세션에 조퇴를 더한 지각+조퇴는 지각을 지키므로 허용한다.
     * 승인 결과가 없는 규정 도입 전 승인은 인정결석으로 본다. 정정은 사유서 심사에서 출석과 함께 한다.
     */
    private fun ensureCompatibleWithApprovedReason(
        sessionId: SessionId,
        memberIds: List<Long>,
        status: AttendanceStatus,
    ) {
        val conflicts =
            absenceReasonPersistencePort.findApproved(sessionId.value, memberIds).any { reason ->
                !(reason.reviewOutcome?.attendanceStatus ?: AttendanceStatus.EXCUSED_ABSENT).acceptsAsApproved(status)
            }
        if (conflicts) throw BusinessException(AttendanceExceptionCode.APPROVED_ABSENCE_REASON_ATTENDANCE_CONFLICT)
    }

    /**
     * 세션 쓰기 잠금 아래에서 검사한다. 지각 기록에 조퇴만, 조퇴 기록에 지각만 덮어쓰면 기존 기록이 사라지므로 전체를 거절한다.
     * 둘이 함께 있으면 LATE_AND_EARLY_LEAVE 로 합치고, 잘못 입력한 기록은 정정 요청(correction)으로 바꾼다.
     */
    private fun ensureKeepsLateAndEarlyLeave(
        sessionId: SessionId,
        memberIds: List<Long>,
        status: AttendanceStatus,
    ) {
        if (status != AttendanceStatus.LATE && status != AttendanceStatus.EARLY_LEAVE) return
        val targets = memberIds.toSet()
        // 조회·집계처럼 회원별로 살아 있는 가장 최근 기록(attendance_id 최대)만 본다.
        val drops =
            attendancePersistencePort
                .findAllBySessionId(sessionId.value)
                .filter { it.memberId.value in targets }
                .groupBy { it.memberId }
                .values
                .any { rows -> rows.maxBy { it.id?.value ?: Long.MIN_VALUE }.status.dropsLateOrEarlyLeaveBy(status) }
        if (drops) throw BusinessException(AttendanceExceptionCode.LATE_AND_EARLY_LEAVE_REQUIRED)
    }

    /**
     * 심사 서비스가 세션 쓰기 잠금을 잡은 상태에서 사유서와 함께 변경한다.
     * 마감 뒤 참여 기록은 인증을 다시 열 때만 지운다. 결석으로 승인하거나 승인을 취소해도 세션 피드백을 계속 쓸 수 있게 한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun updateAttendanceAfterReview(
        session: Session,
        memberId: MemberId,
        status: AttendanceStatus,
    ) {
        val now = clock.instant()
        val reopen = status == AttendanceStatus.PENDING
        if (reopen && !session.canReopenAttendanceAt(now)) {
            throw BusinessException(AttendanceExceptionCode.ATTENDANCE_REOPEN_CLOSED)
        }
        setAttendanceStatus(
            requireNotNull(session.id),
            memberId,
            status,
            now.takeUnless { reopen },
            keepLateParticipation = !reopen,
        )
    }

    /** 기존 출석 행을 갱신한다. [updatedAt]이 null이면 수동 확정을 풀어 코드 인증을 다시 허용한다. */
    private fun setAttendanceStatus(
        sessionId: SessionId,
        memberId: MemberId,
        status: AttendanceStatus,
        updatedAt: Instant?,
        keepLateParticipation: Boolean = false,
    ) {
        val updated =
            attendancePersistencePort.updateStatusByAdmin(
                sessionId = sessionId.value,
                memberIds = listOf(memberId.value),
                status = status,
                updatedAt = updatedAt,
                keepLateParticipation = keepLateParticipation,
            )
        if (updated == 0) throw AttendanceNotFoundException()
    }

    /** 호출자가 세션 쓰기 잠금을 잡은 트랜잭션이어야 한다. 운영진 변경 기록은 보호하고 updatedAt 을 남기지 않는다. */
    @Transactional(
        propagation = Propagation.MANDATORY,
        isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
    )
    @TrackMemberBadges
    fun applySessionPolicyChange(
        session: Session,
        now: Instant,
    ): Int {
        val sessionId = session.id ?: throw SessionNotFoundException()
        val policy = session.attendancePolicy

        return attendancePersistencePort
            .findAllBySessionId(sessionId.value)
            .count { attendance ->
                val newStatus =
                    attendance.recalculateStatusByPolicy(policy.lateStart, policy.absentStart, now)
                        ?: return@count false
                val attendanceId = attendance.id?.value ?: return@count false
                if (newStatus == AttendanceStatus.PENDING) {
                    // 자동 결석(표지 있음) 재개. 표지 없는 기존 결석은 조건에서 걸러진다.
                    attendancePersistencePort.reopenAutoAbsence(attendanceId)
                } else {
                    attendancePersistencePort.updateStatusByPolicy(attendanceId, attendance.status, newStatus)
                }
            }
    }

    /** 이벤트 값이 아니라 잠금 후 읽은 최신 세션 시각으로 맞춘다. */
    @TrackMemberBadges
    fun reconcileAttendancesWithLatestPolicy(sessionId: SessionId): Int {
        val session = sessionPersistencePort.findSessionByIdForUpdate(sessionId.value) ?: return 0
        return applySessionPolicyChange(session, clock.instant())
    }

    /**
     * 공유 잠금 후 최신 마감을 다시 확인해, 그 사이 마감이 연장됐거나 세션이 삭제됐으면 처리하지 않는다.
     * 기수는 호출자가 고르고(활성 기수), 현재 PENDING 인 기록만 바꾼다. 운영진이 PENDING 으로 되돌린 기록도 결석이 된다.
     */
    @TrackMemberBadges
    fun closeExpiredAttendances(
        sessionId: SessionId,
        now: Instant,
    ): Int {
        val session = sessionPersistencePort.findSessionByIdForShare(sessionId.value) ?: return 0

        if (!session.isAttendanceClosedAt(now)) return 0

        return attendancePersistencePort.markAutoAbsence(sessionId.value, now)
    }

    /**
     * 세션 생성 트랜잭션 안(BEFORE_COMMIT)에서 호출돼 세션과 함께 커밋/롤백된다.
     * 멤버가 없는 기수에서도 세션 생성이 실패하지 않도록 기록 없이 끝낸다.
     */
    @TrackMemberBadges
    fun createAttendances(
        sessionId: SessionId,
        cohortId: CohortId,
    ) {
        val memberIds: List<MemberId> = memberQueryUseCase.getMemberIdsByCohortId(cohortId)
        if (memberIds.isEmpty()) return

        val attendances =
            memberIds
                .map { memberId ->
                    Attendance.create(
                        AttendanceCreateCommand(sessionId, memberId),
                    )
                }

        attendancePersistencePort.saveInBatch(attendances)
    }

    @TrackMemberBadges
    fun deleteAttendancesBySessionId(
        sessionId: SessionId,
        deletedAt: Instant,
    ) {
        attendancePersistencePort.softDeleteAllBySessionId(sessionId.value, deletedAt)
    }

    /** 기수 세션 중 출석 기록이 없는 세션에만 만든다. 기존 기록은 그대로 둔다. */
    @TrackMemberBadges
    fun initializeForNewCohortMember(
        memberId: MemberId,
        cohortId: CohortId,
    ) {
        val attendances =
            sessionPersistencePort
                .findAllCohortSessions(cohortId.value)
                .mapNotNull { it.id }
                .filter { attendancePersistencePort.findAttendanceBy(it.value, memberId.value) == null }
                .map { sessionId -> Attendance.create(AttendanceCreateCommand(sessionId, memberId)) }

        attendancePersistencePort.saveInBatch(attendances)
    }
}
