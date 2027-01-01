package core.domain.coffeeChat.talkMenu.aggregate

import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId

/**
 * 약속 한 건에서 참여자 한 명이 보는 토크 메뉴판. 그 약속이 속한 기수의 지금 세트와 그 참여자가 고른 메뉴다.
 *
 * 선택은 참여자마다 따로다. 상대가 고른 메뉴는 여기에 들어오지 않는다.
 * 세트에서 내려간 메뉴를 예전에 골랐던 기록은 남아 있어도 세지 않는다. 지금 세트에 있는 메뉴만 센다.
 */
class CoffeeChatTalkMenuBoard(
    menus: List<CoffeeChatTalkMenu>,
    selectedMenuIds: Set<CoffeeChatTalkMenuId>,
) {
    data class Item(
        val menu: CoffeeChatTalkMenu,
        val selected: Boolean,
    )

    /** 지금 세트의 메뉴. 화면의 자리 순서대로다. */
    val items: List<Item> =
        menus
            .filter { it.isActive }
            .sortedBy { it.displayOrder }
            .map { Item(menu = it, selected = it.id in selectedMenuIds) }

    val totalCount: Int get() = items.size

    val selectedCount: Int get() = items.count { it.selected }

    /**
     * 한 세트([CoffeeChatTalkMenu.SET_SIZE] 개)를 모두 골랐는지.
     * 세트가 아직 등록되지 않았거나 개수가 모자란 기수에서는 고른 수와 무관하게 false 다.
     */
    val completed: Boolean get() = totalCount == CoffeeChatTalkMenu.SET_SIZE && selectedCount == totalCount
}
