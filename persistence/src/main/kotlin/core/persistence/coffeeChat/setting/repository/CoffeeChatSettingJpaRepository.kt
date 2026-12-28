package core.persistence.coffeeChat.setting.repository

import core.entity.coffeeChat.setting.CoffeeChatSettingEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface CoffeeChatSettingJpaRepository : JpaRepository<CoffeeChatSettingEntity, Long> {
    fun findByMemberId(memberId: Long): CoffeeChatSettingEntity?

    fun existsByMemberIdAndIsOpenTrue(memberId: Long): Boolean

    @Query("select s.memberId from CoffeeChatSettingEntity s where s.isOpen = true and s.memberId in :memberIds")
    fun findOpenMemberIdsIn(
        @Param("memberIds") memberIds: Collection<Long>,
    ): List<Long>
}
