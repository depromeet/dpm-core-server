package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class CoffeeChatSettingQueryService(
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
) : CoffeeChatSettingQueryUseCase {
    fun getMySetting(memberId: MemberId): CoffeeChatSettingResponse =
        CoffeeChatSettingResponse.from(getSetting(memberId))

    override fun isOpen(memberId: MemberId): Boolean = coffeeChatSettingPersistencePort.isOpen(memberId)

    override fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId> =
        coffeeChatSettingPersistencePort.findOpenMemberIds(memberIds)

    override fun getSetting(memberId: MemberId): CoffeeChatSetting =
        coffeeChatSettingPersistencePort.findByMemberId(memberId) ?: CoffeeChatSetting.initial(memberId)
}
