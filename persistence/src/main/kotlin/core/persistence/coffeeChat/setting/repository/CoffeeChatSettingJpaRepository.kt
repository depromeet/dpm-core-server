package core.persistence.coffeeChat.setting.repository

import core.entity.coffeeChat.setting.CoffeeChatSettingEntity
import org.springframework.data.jpa.repository.JpaRepository

interface CoffeeChatSettingJpaRepository : JpaRepository<CoffeeChatSettingEntity, Long> {
    fun findByMemberIdAndCohortId(
        memberId: Long,
        cohortId: Long,
    ): CoffeeChatSettingEntity?

    fun findAllByMemberIdAndIsOpenTrue(memberId: Long): List<CoffeeChatSettingEntity>
}
