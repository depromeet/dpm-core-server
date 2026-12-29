package core.entity.memberProfile

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.businessCard.vo.BusinessCardId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

/**
 * 회원 명함(회원당 1행). 관심사는 [BusinessCardInterestEntity] 에 순서와 함께 따로 저장한다.
 * updated_at 은 관심사만 바뀐 저장에도 갱신되도록 저장 시각을 직접 넣는다.
 */
@Entity
@Table(
    name = "business_cards",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_business_cards_member", columnNames = ["member_id"]),
    ],
)
class BusinessCardEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "business_card_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "member_id", nullable = false, updatable = false)
    val memberId: Long,
    @Enumerated(EnumType.STRING)
    @Column(name = "affiliation_type", length = 32)
    var affiliationType: BusinessCardAffiliationType?,
    @Column(name = "affiliation_name", length = 100)
    var affiliationName: String?,
    @Column(name = "introduction", length = 300)
    var introduction: String?,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant,
) {
    fun update(
        card: BusinessCard,
        now: Instant,
    ) {
        affiliationType = card.affiliationType
        affiliationName = card.affiliationName
        introduction = card.introduction
        updatedAt = now
    }

    fun toDomain(interests: List<String>): BusinessCard =
        BusinessCard(
            id = BusinessCardId(this.id),
            memberId = MemberId(this.memberId),
            affiliationType = this.affiliationType,
            affiliationName = this.affiliationName,
            introduction = this.introduction,
            interests = interests,
        )

    companion object {
        fun from(
            card: BusinessCard,
            now: Instant,
        ): BusinessCardEntity =
            BusinessCardEntity(
                memberId = card.memberId.value,
                affiliationType = card.affiliationType,
                affiliationName = card.affiliationName,
                introduction = card.introduction,
                createdAt = now,
                updatedAt = now,
            )
    }
}
