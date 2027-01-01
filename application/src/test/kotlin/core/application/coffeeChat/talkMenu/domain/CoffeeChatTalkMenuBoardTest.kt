package core.application.coffeeChat.talkMenu.domain

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenuBoard
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.vo.CohortId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuBoardTest {
    private val cohort = CohortId(19)

    @Test
    fun `메뉴는 자리 순서대로이고 고른 메뉴만 선택으로 표시한다`() {
        val menus = (9 downTo 1).map { menu(id = 100L + it, displayOrder = it) }

        val board = CoffeeChatTalkMenuBoard(menus, ids(102, 105))

        assertThat(board.items.map { it.menu.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(board.items.filter { it.selected }.map { it.menu.id.value }).containsExactly(102L, 105L)
        assertThat(board.totalCount).isEqualTo(9)
        assertThat(board.selectedCount).isEqualTo(2)
        assertThat(board.completed).isFalse()
    }

    @Test
    fun `9개를 모두 골라야 완료다`() {
        val menus = (1..9).map { menu(id = it.toLong(), displayOrder = it) }

        assertThat(CoffeeChatTalkMenuBoard(menus, ids(1, 2, 3, 4, 5, 6, 7, 8)).completed).isFalse()
        assertThat(CoffeeChatTalkMenuBoard(menus, ids(1, 2, 3, 4, 5, 6, 7, 8, 9)).completed).isTrue()
    }

    @Test
    fun `세트에서 내려간 메뉴와 세트에 없는 메뉴를 고른 기록은 세지 않는다`() {
        val menus = (1..9).map { menu(id = it.toLong(), displayOrder = it) } + menu(id = 50, displayOrder = null)

        val board = CoffeeChatTalkMenuBoard(menus, ids(1, 50, 999))

        assertThat(board.items.map { it.menu.id.value }).doesNotContain(50L)
        assertThat(board.totalCount).isEqualTo(9)
        assertThat(board.selectedCount).isEqualTo(1)
    }

    @Test
    fun `내려간 메뉴를 고른 기록으로는 완료가 되지 않는다`() {
        val menus = (1..9).map { menu(id = it.toLong(), displayOrder = it) } + menu(id = 50, displayOrder = null)

        assertThat(CoffeeChatTalkMenuBoard(menus, ids(1, 2, 3, 4, 5, 6, 7, 8, 50)).completed).isFalse()
    }

    @Test
    fun `세트가 없거나 9개보다 적으면 모두 골라도 완료가 아니다`() {
        val empty = CoffeeChatTalkMenuBoard(emptyList(), emptySet())
        val short =
            CoffeeChatTalkMenuBoard(
                menus = (1..8).map { menu(id = it.toLong(), displayOrder = it) },
                selectedMenuIds = ids(1, 2, 3, 4, 5, 6, 7, 8),
            )

        assertThat(empty.totalCount).isZero()
        assertThat(empty.selectedCount).isZero()
        assertThat(empty.completed).isFalse()
        assertThat(short.selectedCount).isEqualTo(8)
        assertThat(short.completed).isFalse()
    }

    @Test
    fun `메뉴는 자기 기수의 세트에 올라와 있을 때만 고를 수 있다`() {
        assertThat(menu(id = 1, displayOrder = 1).isSelectableIn(cohort)).isTrue()
        assertThat(menu(id = 1, displayOrder = 1).isSelectableIn(CohortId(18))).isFalse()
        assertThat(menu(id = 1, displayOrder = null).isSelectableIn(cohort)).isFalse()
    }

    private fun ids(vararg values: Long): Set<CoffeeChatTalkMenuId> = values.map(::CoffeeChatTalkMenuId).toSet()

    private fun menu(
        id: Long,
        displayOrder: Int?,
    ): CoffeeChatTalkMenu = CoffeeChatTalkMenu(CoffeeChatTalkMenuId(id), cohort, "메뉴$id", displayOrder)
}
