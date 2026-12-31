package core.application.support

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

/**
 * 인메모리 커피챗 설정 저장소. [events] 에 호출 순서를 남겨 "회원 행 잠금 → 자격 확인 → 조회 → 저장" 순서를 검증할 수 있게 한다.
 * 설정은 실제 저장소처럼 (회원, 기수) 마다 따로 둔다. 열림 여부 조회에 함께 거는 회원 자격은 [isCurrentCohortMember] 로 받는다.
 * 실제 행 잠금·외래키·동시 요청은 MySQL 통합 테스트에서 검증한다.
 */
class FakeCoffeeChatSettingPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
    private val isCurrentCohortMember: (MemberId, CohortId) -> Boolean = { _, _ -> true },
) : CoffeeChatSettingPersistencePort {
    private val rows = linkedMapOf<Pair<Long, Long>, CoffeeChatSetting>()

    @Synchronized
    override fun findByMemberIdAndCohortId(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting? {
        events += "find:${memberId.value}"
        return rows[key(memberId, cohortId)]
    }

    @Synchronized
    override fun findActiveMemberSetting(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting? {
        events += "read:${memberId.value}"
        if (!isCurrentCohortMember(memberId, cohortId)) return null
        return rows[key(memberId, cohortId)] ?: CoffeeChatSetting.initial(memberId, cohortId)
    }

    @Synchronized
    override fun saveOpen(
        memberId: MemberId,
        cohortId: CohortId,
        isOpen: Boolean,
    ) {
        events += "saveOpen:${memberId.value}"
        val key = key(memberId, cohortId)
        rows[key] = CoffeeChatSetting.restore(memberId, cohortId, isOpen, rows[key]?.availableTimes.orEmpty())
    }

    @Synchronized
    override fun closeAll(memberId: MemberId) {
        events += "closeAll:${memberId.value}"
        rows.filterKeys { it.first == memberId.value }.forEach { (key, setting) ->
            rows[key] = CoffeeChatSetting.restore(setting.memberId, setting.cohortId, false, setting.availableTimes)
        }
    }

    @Synchronized
    override fun save(setting: CoffeeChatSetting) {
        events += "save:${setting.memberId.value}"
        rows[key(setting.memberId, setting.cohortId)] = setting
    }

    @Synchronized
    override fun isOpen(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean = isCurrentCohortMember(memberId, cohortId) && rows[key(memberId, cohortId)]?.isOpen == true

    @Synchronized
    override fun findOpenMemberIds(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Set<MemberId> = memberIds.filter { isOpen(it, cohortId) }.toSet()

    @Synchronized
    fun stored(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting? = rows[key(memberId, cohortId)]

    @Synchronized
    fun clear() = rows.clear()

    private fun key(
        memberId: MemberId,
        cohortId: CohortId,
    ): Pair<Long, Long> = memberId.value to cohortId.value
}
