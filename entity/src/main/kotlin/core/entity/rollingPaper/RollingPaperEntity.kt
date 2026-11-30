package core.entity.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "rolling_papers")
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
    @Column(name = "is_reply", nullable = false)
    val isReply: Boolean,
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
            senderId = MemberId(this.senderId),
            receiverId = MemberId(this.receiverId),
            cohortId = CohortId(this.cohortId),
            stationery = RollingPaperStationery.valueOf(this.stationery),
            visibility = RollingPaperVisibility.valueOf(this.visibility),
            content = this.content,
            isReply = this.isReply,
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
                isReply = domainModel.isReply,
                requestKey = domainModel.requestKey,
                readAt = domainModel.readAt,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
                deletedAt = domainModel.deletedAt,
            )
    }
}
