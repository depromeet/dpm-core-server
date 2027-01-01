package core.entity.coffeeChat.banner

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

/** 커피챗 홈 이벤트 배너. 이미지는 images 행을 image_id 로 참조하고 물리 FK 는 두지 않는다. */
@Entity
@Table(
    name = "coffee_chat_banners",
    indexes = [
        Index(name = "idx_coffee_chat_banners_cohort_order", columnList = "cohort_id, display_order"),
    ],
)
class CoffeeChatBannerEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "coffee_chat_banner_id", nullable = false, updatable = false)
    val id: Long = 0L,
    @Column(name = "cohort_id", nullable = false, updatable = false)
    val cohortId: Long,
    @Column(name = "image_id", nullable = false)
    val imageId: Long,
    @Column(name = "text", nullable = false, length = 255)
    val text: String,
    @Column(name = "link_url", nullable = false, length = 2048)
    val linkUrl: String,
    @Column(name = "start_at", nullable = false)
    val startAt: Instant,
    @Column(name = "end_at", nullable = false)
    val endAt: Instant,
    @Column(name = "display_order", nullable = false)
    val displayOrder: Int,
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant,
    @Column(name = "updated_at", nullable = false)
    val updatedAt: Instant,
) {
    fun toDomain(): CoffeeChatBanner =
        CoffeeChatBanner(
            id = CoffeeChatBannerId(this.id),
            cohortId = CohortId(this.cohortId),
            imageId = ImageId(this.imageId),
            text = this.text,
            linkUrl = this.linkUrl,
            startAt = this.startAt,
            endAt = this.endAt,
            displayOrder = this.displayOrder,
            createdAt = this.createdAt,
            updatedAt = this.updatedAt,
        )

    companion object {
        fun from(domain: CoffeeChatBanner): CoffeeChatBannerEntity =
            CoffeeChatBannerEntity(
                id = domain.id?.value ?: 0L,
                cohortId = domain.cohortId.value,
                imageId = domain.imageId.value,
                text = domain.text,
                linkUrl = domain.linkUrl,
                startAt = domain.startAt,
                endAt = domain.endAt,
                displayOrder = domain.displayOrder,
                createdAt = domain.createdAt,
                updatedAt = domain.updatedAt,
            )
    }
}
