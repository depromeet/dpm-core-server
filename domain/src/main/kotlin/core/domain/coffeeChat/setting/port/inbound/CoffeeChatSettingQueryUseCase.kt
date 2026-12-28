package core.domain.coffeeChat.setting.port.inbound

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.member.vo.MemberId

/**
 * 다른 기능(탐색·명함·신청)이 회원의 커피챗 수신 설정을 읽는 창구.
 *
 * 닫은 회원은 새 탐색·신청 대상에서 빠진다. 이미 진행 중인 신청과 확정된 일정은 이 값과 무관하게 유지한다.
 * 신청처럼 "지금 열려 있음"을 전제로 쓰기를 하는 흐름은 대상 회원 행을 먼저 잠근 뒤 같은 트랜잭션에서 읽어야
 * 설정 변경과 순서가 엇갈리지 않는다(설정 변경도 회원 행을 먼저 잠근다).
 */
interface CoffeeChatSettingQueryUseCase {
    /** 회원이 커피챗을 열어 두었는지. 설정을 저장한 적이 없으면 false. */
    fun isOpen(memberId: MemberId): Boolean

    /** 주어진 회원 중 커피챗을 열어 둔 회원만 돌려준다. 목록 조회에서 회원마다 따로 묻지 않도록 한 번에 읽는다. */
    fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId>

    /** 회원의 열림 여부와 주간 가능한 시간 줄. 설정을 저장한 적이 없으면 닫힘·빈 목록. */
    fun getSetting(memberId: MemberId): CoffeeChatSetting
}
