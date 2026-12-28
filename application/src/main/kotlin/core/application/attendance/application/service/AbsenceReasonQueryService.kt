package core.application.attendance.application.service

import core.application.attendance.presentation.response.AbsenceReasonImageInfo
import core.application.attendance.presentation.response.ApprovalPreview
import core.application.attendance.presentation.response.LateAllowanceUsage
import core.application.attendance.presentation.response.MyAbsenceReasonResponse
import core.application.attendance.presentation.response.SessionAbsenceReasonItem
import core.application.attendance.presentation.response.SessionAbsenceReasonsResponse
import core.application.common.converter.TimeMapper.instantToLocalDateTime
import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.port.outbound.AbsenceReasonImagePersistencePort
import core.domain.absencereason.port.outbound.AbsenceReasonPersistencePort
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.image.port.outbound.ImagePersistencePort
import core.domain.image.vo.ImageId
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.SessionId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class AbsenceReasonQueryService(
    private val absenceReasonPersistencePort: AbsenceReasonPersistencePort,
    private val absenceReasonImagePersistencePort: AbsenceReasonImagePersistencePort,
    private val imagePersistencePort: ImagePersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val sessionPersistencePort: SessionPersistencePort,
    private val attendancePersistencePort: AttendancePersistencePort,
) {
    /**
     * 로그인한 디퍼가 해당 세션에 제출한 결석 사유서를 조회한다. 제출 이력이 없으면 null 을 반환한다.
     */
    fun getMyAbsenceReason(
        sessionId: SessionId,
        memberId: MemberId,
    ): MyAbsenceReasonResponse? =
        absenceReasonPersistencePort
            .findBySessionIdAndMemberId(sessionId.value, memberId.value)
            ?.let { reason ->
                val imageIds = reason.id?.let { absenceReasonImagePersistencePort.findImageIds(it.value) }.orEmpty()
                val fileNames = findFileNames(imageIds)
                MyAbsenceReasonResponse(
                    contents = reason.contents,
                    status = reason.status.name,
                    imageIds = imageIds.map { it.value },
                    images = imageIds.map { AbsenceReasonImageInfo(it.value, fileNames[it]) },
                    createdAt = instantToLocalDateTime(reason.createdAt),
                    updatedAt = instantToLocalDateTime(reason.updatedAt),
                    reasonType = reason.effectiveReasonType,
                    reviewOutcome = reason.reviewOutcome,
                )
            }

    /**
     * 운영진이 검토할 수 있도록 해당 세션에 제출된 모든 결석 사유서를 제출자 이름과 함께 조회한다.
     */
    fun getSessionAbsenceReasons(sessionId: SessionId): SessionAbsenceReasonsResponse {
        val reasons: List<AbsenceReason> = absenceReasonPersistencePort.findAllBySessionId(sessionId.value)
        if (reasons.isEmpty()) {
            return SessionAbsenceReasonsResponse(emptyList())
        }

        val memberNames: Map<MemberId, String> =
            memberQueryUseCase
                .getMembersByIds(reasons.map { it.memberId })
                .mapNotNull { member -> member.id?.let { it to member.name } }
                .toMap()

        val imageIds: Map<Long, List<ImageId>> =
            absenceReasonImagePersistencePort.findImageIdsByAbsenceReasonIds(reasons.mapNotNull { it.id?.value })
        val fileNames = findFileNames(imageIds.values.flatten())
        val cohortId = sessionPersistencePort.findSessionById(sessionId.value)?.cohortId?.value
        val usage: Map<Long, Int> =
            cohortId
                ?.let {
                    absenceReasonPersistencePort.countLateAllowanceUsage(
                        it,
                        reasons.map {
                                r ->
                            r.memberId.value
                        },
                    )
                }
                .orEmpty()
        val limit = AbsenceReasonType.LATE_ALLOWANCE_LIMIT
        val attendances =
            attendancePersistencePort.findLatestStatuses(
                sessionId.value,
                reasons.map { it.memberId.value },
            )

        val items =
            reasons
                .sortedByDescending { it.createdAt }
                .map { reason ->
                    val reasonImageIds = reason.id?.let { imageIds[it.value] }.orEmpty()
                    val used = usage[reason.memberId.value] ?: 0
                    // 다시 승인할 때는 이 사유서 자신의 사용분을 빼고 계산한다.
                    val usedByOthers = used - if (reason.usesLateAllowance) 1 else 0
                    // 선택지와 같은 내용이면 유형이 고정되고, 자유 입력은 운영진이 정한 유형이 있어도 다시 고를 수 있다.
                    val labelType = AbsenceReasonType.fromLabel(reason.contents)
                    val types = labelType?.let(::listOf) ?: AbsenceReasonType.entries
                    val currentAttendance = attendances[reason.memberId.value]
                    // 규정 도입 전 승인은 재승인해도 바뀌지 않고, 삭제된 세션(기수를 찾지 못함)은 심사할 수 없어 미리보기를 주지 않는다.
                    val approvalPreview =
                        if (cohortId == null ||
                            (reason.status == AbsenceReasonStatus.APPROVED && reason.reviewOutcome == null)
                        ) {
                            emptyList()
                        } else {
                            // 승인할 수 없는 유형은 미리보기에서 뺀다.
                            types.filter { reason.canApproveAs(it, currentAttendance) }.map { type ->
                                val outcome = AbsenceReasonReviewOutcome.of(type, usedByOthers)
                                ApprovalPreview(
                                    type,
                                    type.label,
                                    outcome,
                                    outcome.attendanceStatusOver(currentAttendance),
                                )
                            }
                        }
                    SessionAbsenceReasonItem(
                        memberId = reason.memberId.value,
                        memberName = memberNames[reason.memberId] ?: "",
                        contents = reason.contents,
                        status = reason.status.name,
                        imageIds = reasonImageIds.map { it.value },
                        images = reasonImageIds.map { AbsenceReasonImageInfo(it.value, fileNames[it]) },
                        createdAt = instantToLocalDateTime(reason.createdAt),
                        updatedAt = instantToLocalDateTime(reason.updatedAt),
                        reviewVersion = reason.reviewVersion,
                        reasonType = reason.effectiveReasonType,
                        reviewOutcome = reason.reviewOutcome,
                        approvedAt = instantToLocalDateTime(reason.approvedAt),
                        lateAllowance = LateAllowanceUsage(used = used, limit = limit),
                        approvalPreview = approvalPreview,
                        // 전에 정한 유형으로 승인할 수 없게 됐으면(출석 기록) 다시 골라야 한다.
                        requiresReasonType =
                            labelType == null &&
                                approvalPreview.isNotEmpty() &&
                                reason.reasonType?.let { reason.canApproveAs(it, currentAttendance) } != true,
                        reReviewAvailable =
                            cohortId != null &&
                                reason.status == AbsenceReasonStatus.APPROVED &&
                                reason.reviewOutcome == AbsenceReasonReviewOutcome.LIMIT_EXCEEDED_ABSENT &&
                                used < limit &&
                                reason.reasonType?.let { reason.canApproveAs(it, currentAttendance) } == true,
                    )
                }

        return SessionAbsenceReasonsResponse(items)
    }

    private fun findFileNames(imageIds: List<ImageId>): Map<ImageId, String?> =
        imagePersistencePort
            .findAllByIds(imageIds)
            .mapNotNull { image -> image.id?.let { it to image.originalFileName } }
            .toMap()
}
