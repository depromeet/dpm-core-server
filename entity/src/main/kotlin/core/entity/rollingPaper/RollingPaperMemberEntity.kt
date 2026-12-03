package core.entity.rollingPaper

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.vo.RollingPaperMemberId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

@Entity
@Table(
    name = "rolling_paper_members",
    // 마이그레이션 SQL 과 동일하게 선언한다. 운영은 SQL 이 소스이고, 통합 테스트(ddl-auto=create)에서 이 선언으로 제약이 재현된다.
    // member_id/external_member_id 중 하나만 허용하는 CHECK 는 SQL 에만 두고, 도메인(RollingPaperMember.init)이 항상 보장한다.
    uniqueConstraints = [
        UniqueConstraint(name = "uk_rolling_paper_members_member", columnNames = ["member_id"]),
        UniqueConstraint(name = "uk_rolling_paper_members_external_member", columnNames = ["external_member_id"]),
        UniqueConstraint(name = "uk_rolling_paper_members_invite_slug", columnNames = ["invite_slug"]),
    ],
)
class RollingPaperMemberEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "rolling_paper_member_id", nullable = false, updatable = false)
    val id: Long,
    @Column(name = "member_id", nullable = true)
    val memberId: Long? = null,
    @Column(name = "external_member_id", nullable = true)
    val externalMemberId: Long? = null,
    @Column(name = "invite_slug", nullable = false, length = 32)
    val inviteSlug: String,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
    @Column(name = "updated_at", nullable = true)
    val updatedAt: Instant? = null,
) {
    fun toDomain(): RollingPaperMember =
        RollingPaperMember(
            id = RollingPaperMemberId(this.id),
            memberId = this.memberId?.let { MemberId(it) },
            externalMemberId = this.externalMemberId?.let { ExternalMemberId(it) },
            inviteSlug = this.inviteSlug,
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
        )

    companion object {
        fun from(domainModel: RollingPaperMember): RollingPaperMemberEntity =
            RollingPaperMemberEntity(
                id = domainModel.id?.value ?: 0L,
                memberId = domainModel.memberId?.value,
                externalMemberId = domainModel.externalMemberId?.value,
                inviteSlug = domainModel.inviteSlug,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
            )
    }
}
