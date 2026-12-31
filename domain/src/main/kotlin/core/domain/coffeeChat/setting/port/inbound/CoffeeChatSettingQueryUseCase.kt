package core.domain.coffeeChat.setting.port.inbound

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

/**
 * 다른 기능(탐색·명함·신청)이 회원의 커피챗 수신 설정을 읽는 창구.
 *
 * 기준
 * - 항상 지금 활성 기수의 설정만 본다. 이전 기수에서 열어 둔 설정은 새 기수에 적용되지 않는다.
 * - 현재 기수 활동 회원(디퍼 프로필 카드와 같은 자격)이 아니면 열어 둔 설정이 남아 있어도 닫힌 것으로 본다.
 *   이전 기수만 소속, 가입 승인 대기, 역할 미배정, 활동 정지·종료, 탈퇴·삭제 회원이 여기에 해당한다.
 * - 명함 등록 여부는 보지 않는다. 명함은 열 때 검사하므로, 그 규칙이 생기기 전에 열어 둔 설정은 명함이 없어도 열림이다.
 *   새 신청을 받을 수 있는지나 목록에 보일지를 정할 때는 이 값만 쓰지 말고 명함 등록도 함께 확인한다.
 * - 닫은 회원은 새 탐색·신청 대상에서 빠진다. 이미 진행 중인 신청과 확정된 일정은 이 값과 무관하게 유지한다.
 * - 활성 기수가 없으면 번호가 가장 큰 이전 기수로 넘어가지 않는다. 열림 여부만 판정하는 [isOpen]·[findOpenMemberIds] 는
 *   닫힘·빈 집합이고, 설정을 돌려주는 [getSetting] 은 기수를 찾을 수 없다는 오류(COHORT-404-1)로 끝난다.
 * - 기수를 받는 메서드는 호출자가 한 요청 안에서 이미 구한 활성 기수를 그대로 쓰게 하려는 것이다.
 *   신청 생성처럼 자격 판정·가능한 시간 조회·저장이 같은 기수를 봐야 하는 흐름에서 쓴다. 활성 기수가 아닌 값을 넘기지 않는다.
 *
 * 쓰기 판단에 쓸 때의 호출 계약
 * 새 신청처럼 "지금 열려 있음"을 확인한 뒤에 쓰기를 하는 호출은 아래 순서를 지켜야 설정 변경과 엇갈리지 않는다.
 * 1. 호출자의 가장 바깥 트랜잭션을 READ_COMMITTED 로 시작한다.
 * 2. 관련 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE). 설정 변경과 회원 영구 삭제도 같은 행을 먼저 잠근다.
 * 3. 그 뒤에 같은 트랜잭션에서 [isOpen] 을 읽는다.
 * 기본 격리 수준(REPEATABLE READ)에서는 잠그기 전에 첫 조회를 하면 그때 스냅샷이 고정돼, 잠금을 기다리는 동안 커밋된 닫힘을 보지 못한다.
 * 목록·화면 표시용 조회는 이 순서 없이 읽어도 된다. 그 값은 읽은 직후에 바뀔 수 있다.
 * 이미 받은 신청을 처리할 때(수락·취소 등) 열림 여부를 다시 볼지는 이 포트가 정하지 않는다. 그 규칙은 해당 기능에서 정한다.
 */
interface CoffeeChatSettingQueryUseCase {
    /** 회원이 현재 기수 활동 회원이면서 커피챗을 열어 두었는지. 이번 기수에 설정을 저장한 적이 없으면 false. */
    fun isOpen(memberId: MemberId): Boolean

    /** [isOpen] 과 같은 판정을 호출자가 이미 구한 활성 기수 [cohortId] 로 한다. 활성 기수를 다시 읽지 않는다. */
    fun isOpen(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean

    /** 주어진 회원 중 현재 기수 활동 회원이면서 커피챗을 열어 둔 회원만 돌려준다. 목록 조회에서 회원마다 따로 묻지 않도록 한 번에 읽는다. */
    fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId>

    /**
     * 회원의 현재 기수 열림 여부와 주간 가능한 시간 줄.
     * 이번 기수에 설정을 저장한 적이 없거나 현재 기수 활동 회원이 아니면 닫힘·빈 목록이다.
     * 닫아 둔 회원도 등록한 가능한 시간은 그대로 돌려주므로, 신청 가능 여부는 [CoffeeChatSetting.isOpen] 을 함께 봐야 한다.
     * 열림 여부와 가능한 시간은 같은 시점의 값이라, 열려 있으면 가능한 시간이 한 줄 이상 있다.
     */
    fun getSetting(memberId: MemberId): CoffeeChatSetting

    /** [getSetting] 과 같은 조회를 호출자가 이미 구한 활성 기수 [cohortId] 로 한다. 활성 기수를 다시 읽지 않는다. */
    fun getSetting(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting
}
