package core.domain.coffeeChat.setting.port.outbound

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.member.vo.MemberId

interface CoffeeChatSettingPersistencePort {
    /** 회원의 설정과 가능한 시간 줄을 저장한 순서대로 읽는다. 설정을 저장한 적이 없으면 null. */
    fun findByMemberId(memberId: MemberId): CoffeeChatSetting?

    /** 열림 여부만 저장한다. 설정 행이 없으면 만든다. 가능한 시간 줄은 건드리지 않는다. */
    fun saveOpen(
        memberId: MemberId,
        isOpen: Boolean,
    )

    /** 열림 여부를 저장하고 가능한 시간 줄을 전부 지운 뒤 주어진 순서대로 다시 넣는다. */
    fun save(setting: CoffeeChatSetting)

    /** 회원이 커피챗을 열어 두었는지. 설정을 저장한 적이 없으면 false. */
    fun isOpen(memberId: MemberId): Boolean

    /** 주어진 회원 중 커피챗을 열어 둔 회원만 돌려준다. */
    fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId>
}
