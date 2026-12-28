package core.domain.absencereason.aggregate

import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.port.inbound.command.AbsenceReportCreateCommand
import core.domain.absencereason.vo.AbsenceReasonId
import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 결석 사유서(AbsenceReason) 도메인 모델
 *
 * 디퍼가 특정 세션(Session)의 결석에 대해 제출한 사유서를 나타냅니다.
 * 제출하면 [AbsenceReasonStatus.PENDING] 상태로 생성되며 운영진이 승인하거나 반려합니다.
 */
class AbsenceReason(
    val id: AbsenceReasonId? = null,
    val sessionId: SessionId,
    val memberId: MemberId,
    contents: String,
    status: AbsenceReasonStatus,
    createdAt: Instant? = null,
    updatedAt: Instant? = null,
    reasonType: AbsenceReasonType? = null,
    reviewOutcome: AbsenceReasonReviewOutcome? = null,
    approvedAt: Instant? = null,
) {
    var contents: String = contents
        private set

    var status: AbsenceReasonStatus = status
        private set

    var createdAt: Instant? = createdAt
        private set

    var updatedAt: Instant? = updatedAt
        private set

    /** 저장된 사유 유형. 제출 때 선택지로 정했거나 운영진이 승인할 때 지정한 값이다. */
    var reasonType: AbsenceReasonType? = reasonType
        private set

    /** 승인 결과. 승인 상태에서만 값이 있고, 규정 도입 전 승인은 null 이다. */
    var reviewOutcome: AbsenceReasonReviewOutcome? = reviewOutcome
        private set

    /** 운영진 승인 완료 시각. 지각 인정 한도를 승인 순서로 셀 때 쓴다. 수정 시각과 별개다. */
    var approvedAt: Instant? = approvedAt
        private set

    /**
     * 내용이 선택지 문구면 그 유형이 우선이다. 저장된 유형은 자유 입력에만 쓰고, 없으면 null 이다.
     * 이전 버전 앱이 유형을 지우지 않고 내용만 바꾼 경우에도 선택지 내용과 어긋난 유형으로 판정하지 않는다.
     */
    val effectiveReasonType: AbsenceReasonType?
        get() = AbsenceReasonType.fromLabel(contents) ?: reasonType

    /** 지각 인정 한도를 실제로 사용한 승인인지 */
    val usesLateAllowance: Boolean
        get() = status == AbsenceReasonStatus.APPROVED && reviewOutcome == AbsenceReasonReviewOutcome.LATE_ALLOWANCE

    /**
     * 출석이 [current]인 세션을 [type] 유형으로 승인할 수 있는지. 출석을 알 수 없으면(null) 승인할 수 없다. 이미 참여한 기록을 지각 인정으로 승인하면
     * 출석 결과가 나빠지거나 지각 인정 한도만 쓰므로 막는다. 이미 지각 인정으로 승인된 사유서는 조퇴가 더해져도 다시 심사할 수 있다.
     */
    fun canApproveAs(
        type: AbsenceReasonType,
        current: AttendanceStatus?,
    ): Boolean =
        current != null &&
            (
                type.category != AbsenceReasonType.Category.LATE_ALLOWANCE ||
                    usesLateAllowance ||
                    !current.participated
            )

    /** 조회 시점 이후 다시 승인·반려·재제출된 사유서에는 예전 요청을 적용하지 않는다. */
    val reviewVersion: String
        get() = "${requireNotNull(id).value}:$status:${updatedAt ?: createdAt}"

    /**
     * 사유서를 재제출합니다. [AbsenceReasonStatus.PENDING] 상태로 돌아가며 이전 승인 결과는 지운다.
     *
     * @param contents 새로운 결석 사유
     */
    fun resubmit(contents: String) {
        // 선택지면 그 유형으로, 기존 내용을 그대로 다시 낸 자유 입력이면 운영진이 정한 유형을 유지한다.
        this.reasonType = AbsenceReasonType.fromLabel(contents) ?: reasonType.takeIf { contents == this.contents }
        this.contents = contents
        this.status = AbsenceReasonStatus.PENDING
        this.reviewOutcome = null
        this.approvedAt = null
        this.updatedAt = nextUpdatedAt()
    }

    /**
     * 승인하거나 승인된 사유서의 결과를 다시 정한다. 처음 승인할 때만 [now] 를 승인 시각으로 남겨 재심사해도 승인 순서가 유지된다.
     */
    fun approve(
        type: AbsenceReasonType,
        outcome: AbsenceReasonReviewOutcome,
        now: Instant,
    ) {
        if (status != AbsenceReasonStatus.APPROVED || approvedAt == null) this.approvedAt = now
        this.reasonType = type
        this.reviewOutcome = outcome
        this.status = AbsenceReasonStatus.APPROVED
        this.updatedAt = nextUpdatedAt()
    }

    fun reject() {
        this.status = AbsenceReasonStatus.REJECTED
        this.reviewOutcome = null
        this.approvedAt = null
        this.updatedAt = nextUpdatedAt()
    }

    /** 심사 결과가 이전 상태로 돌아오거나 시스템 시각이 뒤로 가도 이전 심사 버전을 재사용하지 않는다. */
    private fun nextUpdatedAt(): Instant {
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        // MySQL TIMESTAMP(6) 정밀도에서도 연속 변경의 버전이 항상 달라지도록 한다.
        val previous = (updatedAt ?: createdAt)?.truncatedTo(ChronoUnit.MICROS) ?: return now
        return maxOf(now, previous.plus(1, ChronoUnit.MICROS))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AbsenceReason) return false
        return id == other.id && sessionId == other.sessionId && memberId == other.memberId
    }

    override fun hashCode(): Int {
        var result = id?.hashCode() ?: 0
        result = 31 * result + sessionId.hashCode()
        result = 31 * result + memberId.hashCode()
        return result
    }

    override fun toString(): String = "AbsenceReason(id=$id, sessionId=$sessionId, memberId=$memberId, status=$status)"

    companion object {
        fun create(command: AbsenceReportCreateCommand): AbsenceReason =
            AbsenceReason(
                sessionId = command.sessionId,
                memberId = command.memberId,
                contents = command.contents,
                status = AbsenceReasonStatus.PENDING,
                createdAt = Instant.now(),
                reasonType = AbsenceReasonType.fromLabel(command.contents),
            )
    }
}
