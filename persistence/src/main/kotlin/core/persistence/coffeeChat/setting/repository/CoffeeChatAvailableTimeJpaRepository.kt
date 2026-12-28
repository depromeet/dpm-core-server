package core.persistence.coffeeChat.setting.repository

import core.entity.coffeeChat.setting.CoffeeChatAvailableTimeEntity
import org.springframework.data.jpa.repository.JpaRepository

interface CoffeeChatAvailableTimeJpaRepository : JpaRepository<CoffeeChatAvailableTimeEntity, Long> {
    fun findAllByMemberIdOrderBySortOrderAscIdAsc(memberId: Long): List<CoffeeChatAvailableTimeEntity>
}
