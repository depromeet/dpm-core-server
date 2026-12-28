package core.application.support

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.member.vo.MemberId

/**
 * 인메모리 커피챗 설정 저장소. [events] 에 호출 순서를 남겨 "회원 행 잠금 → 조회 → 저장" 순서를 검증할 수 있게 한다.
 * 실제 행 잠금과 동시 요청은 MySQL 통합 테스트에서 검증한다.
 */
class FakeCoffeeChatSettingPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatSettingPersistencePort {
    private val rows = linkedMapOf<Long, CoffeeChatSetting>()

    @Synchronized
    override fun findByMemberId(memberId: MemberId): CoffeeChatSetting? {
        events += "find:${memberId.value}"
        return rows[memberId.value]
    }

    @Synchronized
    override fun saveOpen(
        memberId: MemberId,
        isOpen: Boolean,
    ) {
        events += "saveOpen:${memberId.value}"
        rows[memberId.value] =
            CoffeeChatSetting.restore(memberId, isOpen, rows[memberId.value]?.availableTimes.orEmpty())
    }

    @Synchronized
    override fun save(setting: CoffeeChatSetting) {
        events += "save:${setting.memberId.value}"
        rows[setting.memberId.value] = setting
    }

    @Synchronized
    override fun isOpen(memberId: MemberId): Boolean = rows[memberId.value]?.isOpen == true

    @Synchronized
    override fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId> =
        memberIds.filter { rows[it.value]?.isOpen == true }.toSet()

    @Synchronized
    fun stored(memberId: MemberId): CoffeeChatSetting? = rows[memberId.value]

    @Synchronized
    fun clear() = rows.clear()
}
