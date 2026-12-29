package core.domain.coffeeChat.banner.port.outbound

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import java.time.Instant

interface CoffeeChatBannerPersistencePort {
    fun save(banner: CoffeeChatBanner): CoffeeChatBanner

    fun findById(bannerId: CoffeeChatBannerId): CoffeeChatBanner?

    /** 기수의 모든 배너(노출 전·노출 중·종료 포함). 표시 순서, ID 오름차순. */
    fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatBanner>

    /**
     * 기수에서 [now] 에 노출 중인(시작 <= now < 종료) 배너를 표시 순서, ID 오름차순으로 최대 [limit] 개 반환한다.
     */
    fun findVisible(
        cohortId: CohortId,
        now: Instant,
        limit: Int,
    ): List<CoffeeChatBanner>
}
