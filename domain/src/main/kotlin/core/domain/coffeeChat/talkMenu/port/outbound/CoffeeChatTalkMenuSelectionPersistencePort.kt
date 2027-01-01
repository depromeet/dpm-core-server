package core.domain.coffeeChat.talkMenu.port.outbound

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 약속·참여자·메뉴별 선택 기록 저장소. 고른 메뉴만 행으로 남는다(행이 있으면 선택, 없으면 선택하지 않음).
 *
 * [select], [deselect] 는 호출자가 두 당사자의 회원 행을 잠근 트랜잭션 안에서 부른다.
 * 같은 (약속, 참여자, 메뉴)의 선택 기록은 유니크 키로 한 건만 남는다. 트랜잭션 밖에서 부르면 예외가 난다.
 */
interface CoffeeChatTalkMenuSelectionPersistencePort {
    /** [memberId] 가 [requestId] 약속에서 고른 메뉴의 ID. 세트에서 내려간 메뉴를 골랐던 기록도 들어 있다. */
    fun findSelectedMenuIds(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
    ): Set<CoffeeChatTalkMenuId>

    /** 선택 기록을 남긴다. 이미 있으면 아무것도 바꾸지 않는다(처음 고른 시각이 그대로 남는다). */
    fun select(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
        now: Instant,
    )

    /** 선택 기록을 지운다. 없으면 아무것도 하지 않는다. */
    fun deselect(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
    )
}
