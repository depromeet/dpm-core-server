package core.application.attendance.application.service

import core.application.attendance.application.exception.AbsenceReasonImageAlreadyAttachedException
import core.application.attendance.application.exception.AbsenceReasonNotFoundException
import core.application.attendance.application.exception.AbsenceReasonRequiredException
import core.application.attendance.application.exception.AbsenceReasonReviewConflictException
import core.application.attendance.application.exception.AbsenceReasonTooLongException
import core.application.attendance.application.exception.AttendanceExceptionCode
import core.application.attendance.application.exception.InvalidAbsenceReasonImageException
import core.application.common.exception.BusinessException
import core.application.member.application.service.TrackMemberBadges
import core.application.session.application.exception.SessionNotFoundException
import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.port.inbound.command.AbsenceReasonReviewCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportCreateCommand
import core.domain.absencereason.port.inbound.command.AbsenceReportUpdateCommand
import core.domain.absencereason.port.outbound.AbsenceReasonImageConflictException
import core.domain.absencereason.port.outbound.AbsenceReasonImagePersistencePort
import core.domain.absencereason.port.outbound.AbsenceReasonPersistencePort
import core.domain.attendance.enums.AttendanceStatus
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.port.inbound.MemberQueryUseCase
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

/** 모든 변경은 세션 행 쓰기 잠금을 먼저 잡는다(잠금 순서 세션 -> 출석 -> 사유서). */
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
    private val eventPublisher: ApplicationEventPublisher,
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

    /** 최초 심사 또는 이전 결과의 정정. 출석·사유서 변경은 동일 트랜잭션에서 처리한다. */
    @TrackMemberBadges
    fun reviewAbsenceReason(command: AbsenceReasonReviewCommand) {
        val session = lockSession(command.sessionId)

        val absenceReason =
            absenceReasonPersistencePort
                .findBySessionIdAndMemberId(command.sessionId.value, command.memberId.value)
                ?: throw AbsenceReasonNotFoundException()

        val decision = if (command.approved) AbsenceReasonStatus.APPROVED else AbsenceReasonStatus.REJECTED
        val expectedVersion = command.expectedReviewVersion
        if (expectedVersion != null && expectedVersion != absenceReason.reviewVersion) {
            throw BusinessException(AttendanceExceptionCode.ABSENCE_REASON_REVIEW_VERSION_CONFLICT)
        }
        val attendanceStatus = command.finalAttendanceStatus
        val reversesApproval = absenceReason.status == AbsenceReasonStatus.APPROVED && !command.approved
        if (attendanceStatus != null && (!reversesApproval || attendanceStatus == AttendanceStatus.EXCUSED_ABSENT)) {
            throw BusinessException(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION)
        }
        if (absenceReason.status == decision) return
        if (absenceReason.status != AbsenceReasonStatus.PENDING && expectedVersion == null) {
            throw AbsenceReasonReviewConflictException()
        }
        if (reversesApproval && attendanceStatus == null) {
            throw BusinessException(AttendanceExceptionCode.INVALID_ABSENCE_REASON_CORRECTION)
        }

        val newAttendance = if (command.approved) AttendanceStatus.EXCUSED_ABSENT else attendanceStatus
        if (newAttendance == AttendanceStatus.PENDING &&
            cohortPersistencePort.findById(session.cohortId)?.isActive != true
        ) {
            throw BusinessException(AttendanceExceptionCode.ATTENDANCE_REOPEN_CLOSED)
        }
        if (newAttendance != null) {
            attendanceCommandService.updateAttendanceAfterReview(session, command.memberId, newAttendance)
        }
        if (command.approved) absenceReason.approve() else absenceReason.reject()

        absenceReasonPersistencePort.save(absenceReason)
        eventPublisher.publishEvent(
            AbsenceReasonReviewedEvent(command.sessionId, command.memberId, session.week, command.approved),
        )
    }

    private fun AbsenceReason.ensureEditable() {
        if (status == AbsenceReasonStatus.APPROVED) throw AbsenceReasonReviewConflictException()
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
        /** absence_reasons.contents 컬럼 길이 */
        const val MAX_CONTENTS_LENGTH = 50
    }
}
