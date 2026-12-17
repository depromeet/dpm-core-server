package core.entity.memberProfile

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.domain.memberProfile.socialBadge.vo.SocialBadgeId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.Instant

@Entity
@Table(
    name = "social_badges",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_social_badges_member_type",
            columnNames = ["member_id", "type"],
        ),
    ],
    indexes = [
        Index(name = "idx_social_badges_member_id", columnList = "member_id"),
    ],
)
class SocialBadgeEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "social_badge_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "member_id", nullable = false)
    val memberId: Long,
    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 32)
    val type: SocialBadgeType,
    @Column(name = "url", nullable = false, length = 2048)
    val url: String,
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null,
    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant? = null,
) {
    fun toDomain(): SocialBadge =
        SocialBadge(
            id = SocialBadgeId(this.id),
            memberId = MemberId(this.memberId),
            type = this.type,
            url = this.url,
        )

    companion object {
        fun from(domain: SocialBadge): SocialBadgeEntity =
            SocialBadgeEntity(
                id = domain.id?.value ?: 0L,
                memberId = domain.memberId.value,
                type = domain.type,
                url = domain.url,
            )
    }
}
