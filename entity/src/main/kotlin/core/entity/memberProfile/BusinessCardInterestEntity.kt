package core.entity.memberProfile

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

/**
 * 명함 관심사 하나. display_order 는 회원이 입력한 순서(0부터)다.
 * 같은 글자의 대소문자만 다른 값을 따로 저장할 수 있도록 name 에는 유니크 제약을 두지 않는다(중복은 애플리케이션에서 막는다).
 */
@Entity
@Table(
    name = "business_card_interests",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_business_card_interests_card_order",
            columnNames = ["business_card_id", "display_order"],
        ),
    ],
)
class BusinessCardInterestEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "business_card_interest_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "business_card_id", nullable = false, updatable = false)
    val businessCardId: Long,
    @Column(name = "display_order", nullable = false, updatable = false)
    val displayOrder: Int,
    @Column(name = "name", nullable = false, updatable = false, length = 100)
    val name: String,
)
