package core.entity.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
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
    name = "rolling_papers",
    // 마이그레이션 SQL 과 동일하게 선언한다. 운영은 SQL 이 소스이고, 통합 테스트(ddl-auto=create)에서 이 선언으로 제약이 재현된다.
    // sender_id·receiver_id 는 rolling_paper_members.rolling_paper_member_id(참여자 id)다. 물리 FK 는 없다(레포 관례).
    uniqueConstraints = [
        UniqueConstraint(name = "uk_rolling_papers_sender_request", columnNames = ["sender_id", "request_key"]),
    ],
    indexes = [
        Index(name = "idx_rolling_papers_receiver", columnList = "receiver_id, created_at"),
        Index(name = "idx_rolling_papers_sender", columnList = "sender_id, created_at"),
    ],
)
class RollingPaperEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rolling_paper_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "sender_id", nullable = false)
    val senderId: Long,
    @Column(name = "receiver_id", nullable = false)
    val receiverId: Long,
    @Column(name = "cohort_id", nullable = false)
    val cohortId: Long,
    @Column(nullable = false, length = 50)
    val stationery: String,
    @Column(nullable = false, length = 50)
    val visibility: String,
    @Column(nullable = false, length = 200)
    val content: String,
    @Column(name = "reply_to_id", nullable = true)
    val replyToId: Long? = null,
    @Column(name = "request_key", nullable = false, length = 36)
    val requestKey: String,
    @Column(name = "read_at", nullable = true)
    val readAt: Instant? = null,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
    @Column(name = "updated_at", nullable = true)
    val updatedAt: Instant? = null,
    @Column(name = "deleted_at", nullable = true)
    val deletedAt: Instant? = null,
) {
    fun toDomain(): RollingPaper =
        RollingPaper(
            id = RollingPaperId(this.id),
            senderId = RollingPaperMemberId(this.senderId),
            receiverId = RollingPaperMemberId(this.receiverId),
            cohortId = CohortId(this.cohortId),
            stationery = RollingPaperStationery.valueOf(this.stationery),
            visibility = RollingPaperVisibility.valueOf(this.visibility),
            content = this.content,
            replyToId = this.replyToId?.let { RollingPaperId(it) },
            requestKey = this.requestKey,
            readAt = this.readAt,
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
            deletedAt = this.deletedAt,
        )

    companion object {
        fun from(domainModel: RollingPaper): RollingPaperEntity =
            RollingPaperEntity(
                id = domainModel.id?.value ?: 0L,
                senderId = domainModel.senderId.value,
                receiverId = domainModel.receiverId.value,
                cohortId = domainModel.cohortId.value,
                stationery = domainModel.stationery.name,
                visibility = domainModel.visibility.name,
                content = domainModel.content,
                replyToId = domainModel.replyToId?.value,
                requestKey = domainModel.requestKey,
                readAt = domainModel.readAt,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
                deletedAt = domainModel.deletedAt,
            )
    }
}
