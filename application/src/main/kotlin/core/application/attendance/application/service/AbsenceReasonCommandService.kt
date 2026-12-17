package core.application.attendance.application.service

import core.application.attendance.application.exception.AbsenceReasonImageAlreadyAttachedException
import core.application.attendance.application.exception.AbsenceReasonNotFoundException
import core.application.attendance.application.exception.AbsenceReasonRequiredException
import core.application.attendance.application.exception.AbsenceReasonReviewConflictException
import core.application.attendance.application.exception.AbsenceReasonTooLongException
import core.application.attendance.application.exception.AttendanceExceptionCode
import core.application.attendance.application.exception.AttendanceNotFoundException
import core.application.attendance.application.exception.InvalidAbsenceReasonImageException
import core.application.attendance.presentation.response.AbsenceReasonReviewResponse
import core.application.attendance.presentation.response.LateAllowanceUsage
import core.application.attendance.presentation.response.ReReviewCandidate
import core.application.common.converter.TimeMapper.instantToLocalDateTime
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.member.application.service.TrackMemberBadges
import core.application.session.application.exception.SessionNotFoundException
import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.port.inbound.command.AbsenceReasonReviewCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportCreateCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportUpdateCommand
import core.domain.absencereason.port.outbound.AbsenceReasonImageConflictException
import core.domain.absencereason.port.outbound.AbsenceReasonImagePersistencePort
import core.domain.absencereason.port.outbound.AbsenceReasonPersistencePort
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.event.AbsenceReasonReviewedEvent
import core.domain.notification.event.AbsenceReasonSubmittedEvent
import core.domain.session.aggregate.Session
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.SessionId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 모든 변경은 세션 행 쓰기 잠금을 먼저 잡는다(잠금 순서 세션 -> 회원 -> 출석 -> 사유서). */
@Service
@Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
class AbsenceReasonCommandService(
    private val absenceReasonPersistencePort: AbsenceReasonPersistencePort,
    private val absenceReasonImagePersistencePort: AbsenceReasonImagePersistencePort,
    private val imagePersistencePort: ImagePersistencePort,
    private val sessionPersistencePort: SessionPersistencePort,
    private val cohortPersistencePort: CohortPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val attendanceCommandService: AttendanceCommandService,
    private val attendancePersistencePort: AttendancePersistencePort,
    private val memberPersistencePort: MemberPersistencePort,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    /**
     * 사유서를 검토 대기로 저장한다. 출석 상태는 운영진이 승인할 때 변경한다.
     * 저장 결과에 증빙이 한 장 이상 있어야 한다. 검토 대기 사유서에 같은 내용·같은 첨부로 다시 보내면 아무것도 바꾸지 않는다.
     * 커밋 후 운영진 알림 이벤트를 발행한다.
     */
    @TrackMemberBadges
    fun submitAbsenceReason(command: AbsenceReportCreateCommand) {
        validateRequest(command.sessionId, command.memberId, command.contents, command.imageIds)

        val session: Session = lockSession(command.sessionId)

        val existing =
            absenceReasonPersistencePort.findBySessionIdAndMemberId(command.sessionId.value, command.memberId.value)
        val notifyStaff = existing?.status != AbsenceReasonStatus.PENDING
        existing?.ensureEditable()
        ensureSupportedContents(existing, command.contents)
        val attachment = resolveAttachment(existing, command.sessionId, command.memberId, command.imageIds)
        if (existing != null && attachment.isUnchangedRetryOf(existing, command.contents)) return

        val reason = existing?.apply { resubmit(command.contents) } ?: AbsenceReason.create(command)
        saveWithImages(reason, command.sessionId, command.memberId, attachment)
        if (notifyStaff) publishSubmission(session, command.memberId)
    }

    private fun publishSubmission(
        session: Session,
        memberId: MemberId,
    ) {
        val submitter = memberQueryUseCase.getMemberById(memberId)
        eventPublisher.publishEvent(
            AbsenceReasonSubmittedEvent(
                cohortId = session.cohortId,
                sessionId = requireNotNull(session.id),
                memberId = memberId,
                submitterName = submitter.name,
                week = session.week,
            ),
        )
    }

    /** 본인의 검토 대기·반려 사유서를 수정하고 다시 검토 대기로 둔다. 증빙 조건과 재시도 처리는 제출과 같다. */
    @TrackMemberBadges
    fun updateAbsenceReason(command: AbsenceReportUpdateCommand) {
        validateRequest(command.sessionId, command.memberId, command.contents, command.imageIds)

        val session = lockSession(command.sessionId)

        val absenceReason =
            absenceReasonPersistencePort
                .findBySessionIdAndMemberId(command.sessionId.value, command.memberId.value)
                ?: throw AbsenceReasonNotFoundException()

        absenceReason.ensureEditable()
        val notifyStaff = absenceReason.status == AbsenceReasonStatus.REJECTED
        ensureSupportedContents(absenceReason, command.contents)
        val attachment = resolveAttachment(absenceReason, command.sessionId, command.memberId, command.imageIds)
        if (attachment.isUnchangedRetryOf(absenceReason, command.contents)) return

        absenceReason.resubmit(command.contents)
        saveWithImages(absenceReason, command.sessionId, command.memberId, attachment)
        if (notifyStaff) publishSubmission(session, command.memberId)
    }

    /**
     * 검토 대기·반려 사유서와 첨부 링크를 삭제한다. 삭제된 세션의 사유서도 지울 수 있다.
     */
    @TrackMemberBadges
    fun deleteAbsenceReason(
        sessionId: SessionId,
        memberId: MemberId,
    ) {
        sessionPersistencePort.findSessionByIdForUpdate(sessionId.value)

        val absenceReason =
            absenceReasonPersistencePort
                .findBySessionIdAndMemberId(sessionId.value, memberId.value)
                ?: throw AbsenceReasonNotFoundException()

        absenceReason.ensureEditable()
        absenceReason.id?.let { absenceReasonImagePersistencePort.deleteAll(it.value) }
        absenceReasonPersistencePort.delete(absenceReason)
    }

    /**
     * 최초 심사 또는 이전 결과의 정정. 출석·사유서 변경은 동일 트랜잭션에서 처리한다.
     *
     * 잠금 순서: 세션 -> 회원(·기수 소속) -> 출석 -> 사유서. 회원 잠금으로 같은 회원의 다른 주차 승인을 직렬화해
     * 지각 인정 사용 횟수를 승인 완료 순서대로 센다.
     *
     * 승인 결과는 사유 유형으로 정한다. 출석 인정 유형은 인정결석, 지각 인정 유형은 같은 기수에서 승인 순서로 2회까지 지각이고
     * 이후는 결석(한도 초과)이다. 지각 인정 승인을 반려로 정정해 한도가 비면 한도 초과 결석을 재심사 후보로 돌려준다.
     * 후보는 운영진이 재심사(승인 재요청)할 때만 바뀐다.
     */
    @TrackMemberBadges
    fun reviewAbsenceReason(command: AbsenceReasonReviewCommand): AbsenceReasonReviewResponse {
        val session = lockSession(command.sessionId)
        val memberId = command.memberId.value
        // 회원 행이 없으면 잠글 대상이 없어 한도 직렬화가 깨지므로 진행하지 않는다.
        memberPersistencePort.lockApprovalTargets(listOf(memberId)).singleOrNull() ?: throw MemberNotFoundException()

        val absenceReason =
            absenceReasonPersistencePort.findBySessionIdAndMemberId(command.sessionId.value, memberId)
                ?: throw AbsenceReasonNotFoundException()

        val expectedVersion = command.expectedReviewVersion
        if (expectedVersion != null && expectedVersion != absenceReason.reviewVersion) {
            throw BusinessException(AttendanceExceptionCode.ABSENCE_REASON_REVIEW_VERSION_CONFLICT)
        }
        val attendanceStatus = command.finalAttendanceStatus
        val reversesApproval = absenceReason.status == AbsenceReasonStatus.APPROVED && !command.approved
        if (attendanceStatus != null && (!reversesApproval || attendanceStatus == AttendanceStatus.EXCUSED_ABSENT)) {
            throw BusinessException(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION)
        }
        if (command.approved) return approve(session, absenceReason, command)
        // 반려에는 유형·예상 출석을 쓰지 않는다(보내도 무시).

        val cohortId = session.cohortId.value
        if (absenceReason.status == AbsenceReasonStatus.REJECTED) {
            return result(
                cohortId,
                absenceReason,
                changed = false,
            )
        }
        if (absenceReason.status != AbsenceReasonStatus.PENDING && expectedVersion == null) {
            throw AbsenceReasonReviewConflictException()
        }
        if (reversesApproval && attendanceStatus == null) {
            throw BusinessException(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION)
        }
        if (attendanceStatus == AttendanceStatus.PENDING &&
            cohortPersistencePort.findById(session.cohortId)?.isActive != true
        ) {
            throw BusinessException(AttendanceExceptionCode.ATTENDANCE_REOPEN_CLOSED)
        }
        if (attendanceStatus != null) {
            attendanceCommandService.updateAttendanceAfterReview(session, command.memberId, attendanceStatus)
        }
        val freesLateAllowance = absenceReason.usesLateAllowance
        absenceReason.reject()
        absenceReasonPersistencePort.save(absenceReason)
        eventPublisher.publishEvent(AbsenceReasonReviewedEvent(command.sessionId, command.memberId, session.week, null))
        return result(cohortId, absenceReason, changed = true, includeCandidates = freesLateAllowance)
    }

    /**
     * 승인 또는 승인 결과 재심사. 이미 승인된 사유서는 reviewVersion 을 받은 재심사에서만 결과를 다시 계산하고,
     * 결과(유형·출석)가 같고 실제 출석도 그 결과와 같으면 아무것도 바꾸지 않는다. 버전 없는 같은 결정과
     * 이전 버전 API 의 같은 결정은 이전처럼 무시한다.
     */
    private fun approve(
        session: Session,
        absenceReason: AbsenceReason,
        command: AbsenceReasonReviewCommand,
    ): AbsenceReasonReviewResponse {
        val cohortId = session.cohortId.value
        if (command.expectedAttendanceStatus.let { it != null && it !in APPROVAL_ATTENDANCE_STATUSES }) {
            throw BusinessException(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION)
        }
        val wasApproved = absenceReason.status == AbsenceReasonStatus.APPROVED
        // 규정 도입 전 승인(승인 결과 없음)은 재승인으로 바꾸지 않는다. 불참한 회원에게 새 규정을 적용하려면 출석을 결석으로 지정해 반려한 뒤 다시 승인한다.
        val legacyApproval = wasApproved && absenceReason.reviewOutcome == null
        if (wasApproved && (command.expectedReviewVersion == null || !command.allowReReview || legacyApproval)) {
            return result(
                cohortId,
                absenceReason,
                changed = false,
            )
        }
        if (absenceReason.status == AbsenceReasonStatus.REJECTED && command.expectedReviewVersion == null) {
            throw AbsenceReasonReviewConflictException()
        }

        val type = resolveReasonType(absenceReason, command.reasonType)
        val used = lateAllowanceUsed(cohortId, absenceReason, excludeSelf = true)
        val outcome = AbsenceReasonReviewOutcome.of(type, used)
        // 앱 롤백 중 이전 버전이 출석만 바꿨을 수 있어 실제 출석도 확인한다. 어긋나 있으면 재심사로 결과에 맞춘다.
        val currentAttendance = latestAttendanceStatus(command.sessionId, command.memberId)
        if (currentAttendance == null) throw unknownAttendance(command.sessionId, command.memberId)
        if (!absenceReason.canApproveAs(type, currentAttendance)) {
            throw BusinessException(AttendanceExceptionCode.LATE_ALLOWANCE_BLOCKED_BY_ATTENDANCE)
        }
        val expected = command.expectedAttendanceStatus
        if (expected != null && expected != outcome.attendanceStatus) {
            throw BusinessException(AttendanceExceptionCode.ABSENCE_REASON_EXPECTED_RESULT_CHANGED)
        }
        // 지각 인정에 이미 기록된 조퇴가 있으면 지각+조퇴로 합쳐 조퇴 기록을 지킨다.
        val approvedAttendance = outcome.attendanceStatus.keepingEarlyLeaveOf(currentAttendance)
        if (wasApproved &&
            absenceReason.reasonType == type &&
            absenceReason.reviewOutcome == outcome &&
            currentAttendance == approvedAttendance
        ) {
            return result(cohortId, absenceReason, changed = false)
        }

        val freesLateAllowance = absenceReason.usesLateAllowance && outcome != AbsenceReasonReviewOutcome.LATE_ALLOWANCE
        // 제출자에게 알릴지는 승인 전에 반영돼 있던 출석과 비교한다.
        val previousAttendance = if (wasApproved) currentAttendance else null
        attendanceCommandService.updateAttendanceAfterReview(session, command.memberId, approvedAttendance)
        absenceReason.approve(type, outcome, clock.instant())
        absenceReasonPersistencePort.save(absenceReason)
        // 유형만 바뀌고 제출자가 보는 출석 결과가 같으면 알리지 않는다.
        if (previousAttendance != approvedAttendance) {
            eventPublisher.publishEvent(
                AbsenceReasonReviewedEvent(command.sessionId, command.memberId, session.week, outcome),
            )
        }
        return result(cohortId, absenceReason, changed = true, includeCandidates = freesLateAllowance)
    }

    /** 선택지와 같은 내용이면 그 유형으로 고정한다. 자유 입력은 운영진이 고른 유형, 없으면 이전에 정한 유형을 쓴다. */
    private fun resolveReasonType(
        absenceReason: AbsenceReason,
        requested: AbsenceReasonType?,
    ): AbsenceReasonType {
        val labelType = AbsenceReasonType.fromLabel(absenceReason.contents)
        if (labelType != null) {
            if (requested != null && requested != labelType) {
                throw BusinessException(AttendanceExceptionCode.ABSENCE_REASON_TYPE_MISMATCH)
            }
            return labelType
        }
        return requested ?: absenceReason.reasonType
            ?: throw BusinessException(AttendanceExceptionCode.ABSENCE_REASON_TYPE_REQUIRED)
    }

    private fun lateAllowanceUsed(
        cohortId: Long,
        absenceReason: AbsenceReason,
        excludeSelf: Boolean,
    ): Int {
        val memberId = absenceReason.memberId.value
        val exclude = absenceReason.id?.value.takeIf { excludeSelf }
        return absenceReasonPersistencePort.countLateAllowanceUsage(cohortId, listOf(memberId), exclude)[memberId] ?: 0
    }

    private fun result(
        cohortId: Long,
        absenceReason: AbsenceReason,
        changed: Boolean,
        includeCandidates: Boolean = false,
    ): AbsenceReasonReviewResponse {
        val used = lateAllowanceUsed(cohortId, absenceReason, excludeSelf = false)
        val limit = AbsenceReasonType.LATE_ALLOWANCE_LIMIT
        val candidates =
            if (includeCandidates && used < limit) {
                reReviewCandidates(cohortId, absenceReason.memberId)
            } else {
                emptyList()
            }
        return AbsenceReasonReviewResponse(
            changed = changed,
            status = absenceReason.status.name,
            reasonType = absenceReason.effectiveReasonType,
            reviewOutcome = absenceReason.reviewOutcome,
            reviewVersion = absenceReason.reviewVersion,
            lateAllowance = LateAllowanceUsage(used = used, limit = limit),
            freedLateAllowance = if (includeCandidates) 1 else 0,
            reReviewCandidates = candidates,
        )
    }

    /** 한도 초과로 결석 처리된 같은 기수 승인 사유서를 승인 순서대로. 화면 이동과 재심사 요청에 필요한 값을 담는다. */
    private fun reReviewCandidates(
        cohortId: Long,
        memberId: MemberId,
    ): List<ReReviewCandidate> {
        val reasons = absenceReasonPersistencePort.findLimitExceeded(cohortId, memberId.value)
        if (reasons.isEmpty()) return emptyList()
        val memberName = memberQueryUseCase.getMemberById(memberId).name
        return reasons.mapNotNull { reason ->
            val candidateSession =
                sessionPersistencePort.findSessionById(reason.sessionId.value) ?: return@mapNotNull null
            ReReviewCandidate(
                sessionId = reason.sessionId.value,
                week = candidateSession.week,
                memberId = memberId.value,
                memberName = memberName,
                contents = reason.contents,
                reasonType = reason.reasonType,
                reviewOutcome = reason.reviewOutcome,
                attendanceStatus = latestAttendanceStatus(reason.sessionId, memberId)?.name,
                approvedAt = instantToLocalDateTime(reason.approvedAt),
                reviewVersion = reason.reviewVersion,
            )
        }
    }

    /** 목록의 승인 미리보기와 같은 기준. 기록이 없거나 지금 쓰지 않는 상태면 null 이다. */
    private fun latestAttendanceStatus(
        sessionId: SessionId,
        memberId: MemberId,
    ): AttendanceStatus? =
        attendancePersistencePort.findLatestStatuses(sessionId.value, listOf(memberId.value))[memberId.value]

    private fun unknownAttendance(
        sessionId: SessionId,
        memberId: MemberId,
    ): BusinessException =
        if (attendancePersistencePort.countActiveAttendances(sessionId.value, listOf(memberId.value)) == 0) {
            AttendanceNotFoundException()
        } else {
            BusinessException(AttendanceExceptionCode.ATTENDANCE_STATUS_UNSUPPORTED)
        }

    private fun AbsenceReason.ensureEditable() {
        if (status == AbsenceReasonStatus.APPROVED) throw AbsenceReasonReviewConflictException()
    }

    /**
     * 신규·변경 사유는 정해진 선택지만 허용한다. 규정 도입 전 자유 입력 사유서는 원문을 그대로 다시 낼 때만 유지한다.
     */
    private fun ensureSupportedContents(
        existing: AbsenceReason?,
        contents: String,
    ) {
        if (AbsenceReasonType.fromLabel(contents) != null) return
        if (existing != null && existing.contents == contents) return
        throw BusinessException(AttendanceExceptionCode.UNSUPPORTED_ABSENCE_REASON_TYPE)
    }

    private fun lockSession(sessionId: SessionId): Session =
        sessionPersistencePort.findSessionByIdForUpdate(sessionId.value) ?: throw SessionNotFoundException()

    private fun validateRequest(
        sessionId: SessionId,
        memberId: MemberId,
        contents: String,
        imageIds: List<ImageId>?,
    ) {
        if (contents.isBlank()) throw AbsenceReasonRequiredException()
        // VARCHAR(50) 은 문자 수 기준이라 UTF-16 길이가 아니라 코드 포인트로 센다.
        if (contents.codePointCount(0, contents.length) > MAX_CONTENTS_LENGTH) throw AbsenceReasonTooLongException()
        if (imageIds == null) return
        // 빈 목록은 증빙을 모두 지우는 요청이라 저장 결과에 증빙이 남지 않는다.
        if (imageIds.isEmpty()) {
            throw attachRejected(
                sessionId,
                memberId,
                0,
                InvalidAbsenceReasonImageException(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED),
            )
        }
        if (imageIds.any { it.value <= 0 }) throw attachRejected(sessionId, memberId, imageIds.size)
        if (imageIds.toSet().size != imageIds.size) {
            throw attachRejected(
                sessionId,
                memberId,
                imageIds.size,
                InvalidAbsenceReasonImageException(AttendanceExceptionCode.DUPLICATE_ABSENCE_REASON_IMAGE),
            )
        }
    }

    /**
     * 저장 후 남을 첨부를 정하고 검증한다. 세션 잠금 안에서 DB 만 읽는다(외부 저장소 호출 없음).
     *
     * [imageIds] 가 null 이면 기존 첨부를 유지한다. 기존 첨부가 없으면(새 사유서, 증빙 필수화 전 사유서) 증빙 누락으로 거절한다.
     * 값이 있으면 모두 본인 이미지여야 하고, 다른 사유서에 붙어 있지 않아야 하며, 해시를 아는 이미지끼리 내용이 같으면 안 된다.
     * 해시가 없는 기존 이미지는 내용을 알 수 없어 내용 중복 판정에서 뺀다.
     */
    private fun resolveAttachment(
        existing: AbsenceReason?,
        sessionId: SessionId,
        memberId: MemberId,
        imageIds: List<ImageId>?,
    ): Attachment {
        val existingId = existing?.id?.value
        val current = existingId?.let { absenceReasonImagePersistencePort.findImageIds(it) }.orEmpty()
        if (imageIds == null) {
            if (current.isEmpty()) {
                throw attachRejected(
                    sessionId,
                    memberId,
                    0,
                    InvalidAbsenceReasonImageException(AttendanceExceptionCode.ABSENCE_REASON_EVIDENCE_REQUIRED),
                )
            }
            return Attachment(current, replace = false)
        }

        val images = imagePersistencePort.findAllByIds(imageIds)
        if (images.size != imageIds.size || images.any { !it.isOwnedBy(memberId) }) {
            throw attachRejected(sessionId, memberId, imageIds.size)
        }
        val hashes = images.mapNotNull { it.contentSha256 }
        if (hashes.toSet().size != hashes.size) {
            throw attachRejected(
                sessionId,
                memberId,
                imageIds.size,
                InvalidAbsenceReasonImageException(AttendanceExceptionCode.DUPLICATE_ABSENCE_REASON_IMAGE_CONTENT),
            )
        }
        val attachedElsewhere =
            absenceReasonImagePersistencePort
                .findAbsenceReasonIdsByImageIds(imageIds)
                .any { (_, linkedReasonId) -> linkedReasonId != existingId }
        if (attachedElsewhere) {
            throw attachRejected(sessionId, memberId, imageIds.size, AbsenceReasonImageAlreadyAttachedException())
        }
        return Attachment(imageIds, replace = imageIds != current)
    }

    /**
     * 사유서와 첨부를 같은 트랜잭션에서 저장한다. 첨부 교체가 실패하면 사유서 변경까지 롤백되어 이전 기록이 남는다.
     * 일반 중복 첨부는 [resolveAttachment] 에서 미리 거르고, 다른 세션의 동시 첨부는 UNIQUE 제약으로 막는다.
     */
    private fun saveWithImages(
        absenceReason: AbsenceReason,
        sessionId: SessionId,
        memberId: MemberId,
        attachment: Attachment,
    ) {
        val absenceReasonId = requireNotNull(absenceReasonPersistencePort.save(absenceReason).id).value
        if (!attachment.replace) return
        try {
            absenceReasonImagePersistencePort.replaceImages(absenceReasonId, attachment.imageIds)
        } catch (_: AbsenceReasonImageConflictException) {
            throw attachRejected(
                sessionId,
                memberId,
                attachment.imageIds.size,
                AbsenceReasonImageAlreadyAttachedException(),
            )
        }
    }

    /** 첨부 단계 실패를 진단할 수 있게 남긴다. 이미지 원본·URL·파일명은 남기지 않는다. */
    private fun attachRejected(
        sessionId: SessionId,
        memberId: MemberId,
        imageCount: Int,
        exception: BusinessException = InvalidAbsenceReasonImageException(),
    ): BusinessException {
        logger.info {
            "[absence-reason] stage=ATTACH 첨부 거절: code=${exception.getCode().getCode()}, " +
                "sessionId=${sessionId.value}, memberId=${memberId.value}, imageCount=$imageCount"
        }
        return exception
    }

    /** 저장 후 남을 첨부. [replace] 가 false 면 기존 링크를 건드리지 않는다. */
    private data class Attachment(
        val imageIds: List<ImageId>,
        val replace: Boolean,
    ) {
        /** 검토 대기 사유서에 같은 내용·같은 첨부를 다시 보낸 재시도. 기록·알림·심사 버전을 바꾸지 않는다. */
        fun isUnchangedRetryOf(
            reason: AbsenceReason,
            contents: String,
        ): Boolean = reason.status == AbsenceReasonStatus.PENDING && reason.contents == contents && !replace
    }

    companion object {
        /** 승인으로 나올 수 있는 출석 상태. expectedAttendanceStatus 에 다른 값이 오면 요청 오류다. */
        private val APPROVAL_ATTENDANCE_STATUSES =
            AbsenceReasonReviewOutcome.entries.map { it.attendanceStatus }.toSet()

        /** absence_reasons.contents 컬럼 길이 */
        const val MAX_CONTENTS_LENGTH = 50
    }
}
