package core.persistence.coffeeChat.banner.repository

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import core.entity.coffeeChat.banner.CoffeeChatBannerEntity
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
@Transactional(readOnly = true)
class CoffeeChatBannerRepository(
    private val jpaRepository: CoffeeChatBannerJpaRepository,
) : CoffeeChatBannerPersistencePort {
    @Transactional
    override fun save(banner: CoffeeChatBanner): CoffeeChatBanner =
        jpaRepository.save(CoffeeChatBannerEntity.from(banner)).toDomain()

    override fun findById(bannerId: CoffeeChatBannerId): CoffeeChatBanner? =
        jpaRepository.findByIdOrNull(bannerId.value)?.toDomain()

    override fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatBanner> =
        jpaRepository.findAllByCohortIdOrderByDisplayOrderAscIdAsc(cohortId.value).map { it.toDomain() }

    override fun findVisible(
        cohortId: CohortId,
        now: Instant,
        limit: Int,
    ): List<CoffeeChatBanner> =
        jpaRepository.findVisible(cohortId.value, now, PageRequest.of(0, limit)).map { it.toDomain() }
}
