package core.domain.coffeeChat.setting.port.outbound

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

interface CoffeeChatSettingPersistencePort {
    /**
     * 변경 경로용. 회원이 [cohortId] 기수에서 저장한 설정과 가능한 시간 줄을 저장한 순서대로 읽는다. 저장한 적이 없으면 null.
     * 설정 행과 가능한 시간을 따로 읽으므로, 같은 회원의 변경이 끼어들지 못하게 회원 행을 잠근 트랜잭션 안에서만 쓴다.
     * 잠금 없이 읽는 조회는 [findActiveMemberSetting] 을 쓴다.
     */
    fun findByMemberIdAndCohortId(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting?

    /**
     * 조회용. [cohortId] 기수의 활동 회원 자격, 설정 행, 가능한 시간 줄을 SQL 한 문장으로 함께 읽는다.
     * 셋이 같은 시점의 값이라, 읽는 도중 다른 트랜잭션이 커밋해도 "열려 있는데 가능한 시간이 없는" 것처럼
     * 저장된 적 없는 조합이 나오지 않는다.
     * 활동 회원이 아니면 null, 활동 회원인데 이 기수에 저장한 설정이 없으면 닫힘·빈 목록이다.
     */
    fun findActiveMemberSetting(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting?

    /** [cohortId] 기수 설정의 열림 여부만 저장한다. 설정 행이 없으면 만든다. 가능한 시간 줄은 건드리지 않는다. */
    fun saveOpen(
        memberId: MemberId,
        cohortId: CohortId,
        isOpen: Boolean,
    )

    /**
     * 회원이 열어 둔 설정을 기수와 무관하게 모두 닫는다. 열어 둔 설정이 없으면 아무것도 바꾸지 않고, 설정 행을 새로 만들지도 않는다.
     * 가능한 시간 줄은 건드리지 않는다. 회원 행을 잠근 트랜잭션 안에서만 쓴다.
     */
    fun closeAll(memberId: MemberId)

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
