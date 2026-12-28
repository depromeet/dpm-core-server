package core.persistence.coffeeChat.setting.repository

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.member.vo.MemberId
import core.entity.coffeeChat.setting.CoffeeChatAvailableTimeEntity
import core.entity.coffeeChat.setting.CoffeeChatSettingEntity
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
@Transactional(readOnly = true)
class CoffeeChatSettingRepository(
    private val settingJpaRepository: CoffeeChatSettingJpaRepository,
    private val availableTimeJpaRepository: CoffeeChatAvailableTimeJpaRepository,
) : CoffeeChatSettingPersistencePort {
    override fun findByMemberId(memberId: MemberId): CoffeeChatSetting? {
        val setting = settingJpaRepository.findByMemberId(memberId.value) ?: return null
        val availableTimes =
            availableTimeJpaRepository
                .findAllByMemberIdOrderBySortOrderAscIdAsc(memberId.value)
                .map { it.toDomain() }
        return CoffeeChatSetting.restore(memberId, setting.isOpen, availableTimes)
    }

    @Transactional
    override fun saveOpen(
        memberId: MemberId,
        isOpen: Boolean,
    ) {
        val setting = settingJpaRepository.findByMemberId(memberId.value)
        if (setting == null) {
            settingJpaRepository.save(CoffeeChatSettingEntity(memberId = memberId.value, isOpen = isOpen))
        } else {
            setting.isOpen = isOpen
        }
    }

    @Transactional
    override fun save(setting: CoffeeChatSetting) {
        val memberId = setting.memberId.value
        saveOpen(setting.memberId, setting.isOpen)
        // 기존 줄은 읽어 온 뒤 PK 로 하나씩 지운다. member_id 조건으로 한 번에 지우면 보조 인덱스 범위에 잠금이 걸려
        // 다른 회원의 동시 저장과 서로 기다릴 수 있다.
        availableTimeJpaRepository.deleteAll(
            availableTimeJpaRepository.findAllByMemberIdOrderBySortOrderAscIdAsc(memberId),
        )
        availableTimeJpaRepository.flush()
        availableTimeJpaRepository.saveAll(
            setting.availableTimes.mapIndexed { index, time ->
                CoffeeChatAvailableTimeEntity.from(memberId = memberId, sortOrder = index, domain = time)
            },
        )
    }

    override fun isOpen(memberId: MemberId): Boolean =
        settingJpaRepository.existsByMemberIdAndIsOpenTrue(memberId.value)

    override fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId> {
        if (memberIds.isEmpty()) return emptySet()
        return settingJpaRepository
            .findOpenMemberIdsIn(memberIds.map { it.value }.toSet())
            .map(::MemberId)
            .toSet()
    }
}
