package core.domain.coffeeChat.setting.port.outbound

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

interface CoffeeChatSettingPersistencePort {
    /** 회원이 [cohortId] 기수에서 저장한 설정과 가능한 시간 줄을 저장한 순서대로 읽는다. 저장한 적이 없으면 null. */
    fun findByMemberIdAndCohortId(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting?

    /** [cohortId] 기수 설정의 열림 여부만 저장한다. 설정 행이 없으면 만든다. 가능한 시간 줄은 건드리지 않는다. */
    fun saveOpen(
        memberId: MemberId,
        cohortId: CohortId,
        isOpen: Boolean,
    )

    /** 설정의 기수에 열림 여부를 저장하고 그 설정의 가능한 시간 줄을 전부 지운 뒤 주어진 순서대로 다시 넣는다. */
    fun save(setting: CoffeeChatSetting)

    /**
     * 회원이 [cohortId] 기수의 활동 회원이면서 그 기수 설정을 열어 두었는지.
     * 활동 회원이 아니면(이전 기수만 소속, 승인 대기, 역할 미배정, 활동 정지·종료, 탈퇴·삭제) 열어 둔 설정이 남아 있어도 false.
     */
    fun isOpen(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean

    /** 주어진 회원 중 [cohortId] 기수의 활동 회원이면서 그 기수 설정을 열어 둔 회원만 돌려준다. */
    fun findOpenMemberIds(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Set<MemberId>
}
