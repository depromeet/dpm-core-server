package core.entity.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperGiftId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

@Entity
@Table(
    name = "rolling_paper_gifts",
    // 마이그레이션 SQL 과 동일하게 선언한다. 운영은 SQL 이 소스이고, 통합 테스트(ddl-auto=create)에서 이 선언으로 제약이 재현된다.
    // sender_id 는 rolling_paper_members.rolling_paper_member_id(참여자 id), rolling_paper_id 는 rolling_papers 논리 참조다(물리 FK 없음, 레포 관례).
    uniqueConstraints = [
        UniqueConstraint(
            name = RollingPaperGiftEntity.SENDER_REQUEST_UNIQUE,
            columnNames = ["sender_id", "request_key"],
        ),
        UniqueConstraint(name = RollingPaperGiftEntity.TOKEN_UNIQUE, columnNames = ["token"]),
        UniqueConstraint(name = RollingPaperGiftEntity.ROLLING_PAPER_UNIQUE, columnNames = ["rolling_paper_id"]),
    ],
    indexes = [
        Index(name = "idx_rolling_paper_gifts_sender", columnList = "sender_id, cohort_id, status"),
    ],
)
class RollingPaperGiftEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rolling_paper_gift_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "cohort_id", nullable = false)
    val cohortId: Long,
    @Column(name = "sender_id", nullable = false)
    val senderId: Long,
    @Column(name = "recipient_name", nullable = false, length = 10)
    val recipientName: String,
    @Column(nullable = false, length = 50)
    val stationery: String,
    @Column(nullable = false, length = 50)
    val visibility: String,
    @Column(nullable = false, length = 200)
    val content: String,
    @Column(name = "token", nullable = false, length = 16)
    val token: String,
    @Column(name = "status", nullable = false, length = 10)
    val status: String,
    @Column(name = "request_key", nullable = false, length = 36)
    val requestKey: String,
    @Column(name = "rolling_paper_id", nullable = true)
    val rollingPaperId: Long? = null,
    @Column(name = "sent_at", nullable = true)
    val sentAt: Instant? = null,
    @Column(name = "claimed_at", nullable = true)
    val claimedAt: Instant? = null,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
    @Column(name = "updated_at", nullable = true)
    val updatedAt: Instant? = null,
    @Column(name = "hidden_at", nullable = true)
    val hiddenAt: Instant? = null,
) {
    fun toDomain(): RollingPaperGift =
        RollingPaperGift(
            id = RollingPaperGiftId(this.id),
            cohortId = CohortId(this.cohortId),
            senderId = RollingPaperMemberId(this.senderId),
            recipientName = this.recipientName,
            stationery = RollingPaperStationery.valueOf(this.stationery),
            visibility = RollingPaperVisibility.valueOf(this.visibility),
            content = this.content,
            token = this.token,
            requestKey = this.requestKey,
            status = RollingPaperGiftStatus.valueOf(this.status),
            rollingPaperId = this.rollingPaperId?.let { RollingPaperId(it) },
            sentAt = this.sentAt,
            claimedAt = this.claimedAt,
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
            hiddenAt = this.hiddenAt,
        )

    companion object {
        const val SENDER_REQUEST_UNIQUE = "uk_rolling_paper_gifts_sender_request"
        const val TOKEN_UNIQUE = "uk_rolling_paper_gifts_token"
        const val ROLLING_PAPER_UNIQUE = "uk_rolling_paper_gifts_rolling_paper"

        fun from(domainModel: RollingPaperGift): RollingPaperGiftEntity =
            RollingPaperGiftEntity(
                id = domainModel.id?.value ?: 0L,
                cohortId = domainModel.cohortId.value,
                senderId = domainModel.senderId.value,
                recipientName = domainModel.recipientName,
                stationery = domainModel.stationery.name,
                visibility = domainModel.visibility.name,
                content = domainModel.content,
                token = domainModel.token,
                status = domainModel.status.name,
                requestKey = domainModel.requestKey,
                rollingPaperId = domainModel.rollingPaperId?.value,
                sentAt = domainModel.sentAt,
                claimedAt = domainModel.claimedAt,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
                hiddenAt = domainModel.hiddenAt,
            )
    }
}
