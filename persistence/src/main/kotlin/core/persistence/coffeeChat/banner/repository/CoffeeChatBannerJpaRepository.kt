package core.persistence.coffeeChat.banner.repository

import core.entity.coffeeChat.banner.CoffeeChatBannerEntity
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface CoffeeChatBannerJpaRepository : JpaRepository<CoffeeChatBannerEntity, Long> {
    fun findAllByCohortIdOrderByDisplayOrderAscIdAsc(cohortId: Long): List<CoffeeChatBannerEntity>

    @Query(
        """
        select b from CoffeeChatBannerEntity b
        where b.cohortId = :cohortId
          and b.startAt <= :now
          and b.endAt > :now
        order by b.displayOrder asc, b.id asc
        """,
    )
    fun findVisible(
        @Param("cohortId") cohortId: Long,
        @Param("now") now: Instant,
        pageable: Pageable,
    ): List<CoffeeChatBannerEntity>
}
