package core.entity.absencereason

import core.domain.absencereason.aggregate.AbsenceReason
import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.absencereason.enums.AbsenceReasonStatus
import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.absencereason.vo.AbsenceReasonId
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(
    name = "absence_reasons",
    indexes = [Index(name = "idx_absence_reasons_member_status", columnList = "member_id, status")],
)
class AbsenceReasonEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "absence_reason_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "session_id", nullable = false)
    val sessionId: Long,
    @Column(name = "member_id", nullable = false)
    val memberId: Long,
    @Column(nullable = false, length = 50)
    val contents: String,
    @Column(nullable = false)
    val status: String,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
    @Column(name = "updated_at", nullable = true)
    val updatedAt: Instant? = null,
    @Column(name = "reason_type", length = 50)
    val reasonType: String? = null,
    @Column(name = "review_outcome", length = 50)
    val reviewOutcome: String? = null,
    @Column(name = "approved_at")
    val approvedAt: Instant? = null,
) {
    /**
     * 승인 결과·승인 시각은 승인 상태에서만 의미가 있다. 앱 롤백 기간에 구버전 앱이 상태만 바꾼(반려·재제출) 행에
     * 남은 값은 읽지 않는다.
     */
    fun toDomain(): AbsenceReason {
        val approved = this.status == AbsenceReasonStatus.APPROVED.name
        return AbsenceReason(
            id = AbsenceReasonId(this.id),
            sessionId = SessionId(this.sessionId),
            memberId = MemberId(this.memberId),
            contents = this.contents,
            status = AbsenceReasonStatus.valueOf(this.status),
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
            reasonType = this.reasonType?.let(AbsenceReasonType::valueOf),
            reviewOutcome = this.reviewOutcome?.takeIf { approved }?.let(AbsenceReasonReviewOutcome::valueOf),
            approvedAt = this.approvedAt?.takeIf { approved },
        )
    }

    companion object {
        fun from(domainModel: AbsenceReason): AbsenceReasonEntity =
            AbsenceReasonEntity(
                id = domainModel.id?.value ?: 0L,
                sessionId = domainModel.sessionId.value,
                memberId = domainModel.memberId.value,
                contents = domainModel.contents,
                status = domainModel.status.name,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
                reasonType = domainModel.reasonType?.name,
                reviewOutcome = domainModel.reviewOutcome?.name,
                approvedAt = domainModel.approvedAt,
            )
    }
}
