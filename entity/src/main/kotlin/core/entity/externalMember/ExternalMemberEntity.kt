package core.entity.externalMember

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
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
    name = "external_members",
    // 마이그레이션 SQL 과 동일하게 선언한다. 운영은 SQL 이 소스이고, 통합 테스트(ddl-auto=create)에서 이 선언으로 제약이 재현된다.
    uniqueConstraints = [
        UniqueConstraint(name = "uk_external_members_provider_external", columnNames = ["provider", "external_id"]),
    ],
)
class ExternalMemberEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "external_member_id", nullable = false, updatable = false)
    val id: Long,
    @Column(nullable = false, length = 20)
    val provider: String,
    @Column(name = "external_id", nullable = false)
    val externalId: String,
    @Column(nullable = false, length = 100)
    val name: String,
    @Column(nullable = true)
    val email: String? = null,
    @Column(name = "created_at", nullable = true)
    val createdAt: Instant? = null,
    @Column(name = "updated_at", nullable = true)
    val updatedAt: Instant? = null,
    @Column(name = "deleted_at", nullable = true)
    val deletedAt: Instant? = null,
) {
    fun toDomain(): ExternalMember =
        ExternalMember(
            id = ExternalMemberId(this.id),
            provider = OAuthProvider.valueOf(this.provider),
            externalId = this.externalId,
            name = this.name,
            email = this.email,
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
            deletedAt = this.deletedAt,
        )

    companion object {
        fun from(domainModel: ExternalMember): ExternalMemberEntity =
            ExternalMemberEntity(
                id = domainModel.id?.value ?: 0L,
                provider = domainModel.provider.name,
                externalId = domainModel.externalId,
                name = domainModel.name,
                email = domainModel.email,
                createdAt = domainModel.createdAt,
                updatedAt = domainModel.updatedAt,
                deletedAt = domainModel.deletedAt,
            )
    }
}
