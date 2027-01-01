package core.application.coffeeChat.talkMenu.domain

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.service.CoffeeChatTalkMenuReplacement
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuSet
import core.domain.cohort.vo.CohortId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuReplacementTest {
    @Test
    fun `메뉴가 없는 기수는 9개를 모두 새로 만든다`() {
        val plan = CoffeeChatTalkMenuReplacement.plan(emptyList(), set())

        assertThat(plan.map { it.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(plan.map { it.content }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
        assertThat(plan.map { it.reuse }).containsOnlyNulls()
    }

    @Test
    fun `순서만 바꾸면 같은 메뉴를 새 자리에 다시 쓴다`() {
        val existing = (1..9).map { menu(id = it.toLong(), content = "메뉴$it", displayOrder = it) }

        val plan = CoffeeChatTalkMenuReplacement.plan(existing, set((9 downTo 1).map { "메뉴$it" }))

        assertThat(plan.map { it.reuse?.value }).containsExactly(9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L)
        assertThat(plan.map { it.displayOrder }).containsExactlyElementsOf(1..9)
    }

    @Test
    fun `문구를 고친 자리만 새 메뉴가 된다`() {
        val existing = (1..9).map { menu(id = it.toLong(), content = "메뉴$it", displayOrder = it) }

        val plan = CoffeeChatTalkMenuReplacement.plan(existing, set(5 to "고친 메뉴"))

        assertThat(plan.single { it.displayOrder == 5 }.reuse).isNull()
        assertThat(plan.filter { it.displayOrder != 5 }.map { it.reuse?.value })
            .containsExactly(1L, 2L, 3L, 4L, 6L, 7L, 8L, 9L)
    }

    @Test
    fun `세트에서 내려간 메뉴의 문구를 다시 넣으면 그 메뉴를 다시 쓴다`() {
        val existing =
            (1..9).map { menu(id = it.toLong(), content = "메뉴$it", displayOrder = it) } +
                menu(id = 10, content = "예전 메뉴", displayOrder = null)

        val plan = CoffeeChatTalkMenuReplacement.plan(existing, set(1 to "예전 메뉴"))

        assertThat(plan.first().reuse).isEqualTo(CoffeeChatTalkMenuId(10))
    }

    @Test
    fun `같은 문구가 여러 행이면 올라와 있는 메뉴를, 없으면 먼저 만든 메뉴를 쓴다`() {
        val retiredOnly =
            listOf(
                menu(id = 7, content = "메뉴1", displayOrder = null),
                menu(id = 3, content = "메뉴1", displayOrder = null),
            )
        val withActive = retiredOnly + menu(id = 9, content = "메뉴1", displayOrder = 4)

        assertThat(CoffeeChatTalkMenuReplacement.plan(retiredOnly, set()).first().reuse?.value).isEqualTo(3L)
        assertThat(CoffeeChatTalkMenuReplacement.plan(withActive, set()).first().reuse?.value).isEqualTo(9L)
    }

    @Test
    fun `문구는 글자 그대로 비교한다`() {
        val existing = listOf(menu(id = 1, content = "Coffee", displayOrder = 1))

        val plan = CoffeeChatTalkMenuReplacement.plan(existing, set(1 to "coffee"))

        assertThat(plan.first().reuse).isNull()
    }

    @Test
    fun `지금 세트와 문구와 순서가 모두 같을 때만 바뀐 것이 없다고 본다`() {
        val existing =
            (1..9).map { menu(id = it.toLong(), content = "메뉴$it", displayOrder = it) } +
                menu(id = 10, content = "예전 메뉴", displayOrder = null)

        assertThat(CoffeeChatTalkMenuReplacement.isUnchanged(existing, set())).isTrue()
        assertThat(CoffeeChatTalkMenuReplacement.isUnchanged(existing, set((9 downTo 1).map { "메뉴$it" }))).isFalse()
        assertThat(CoffeeChatTalkMenuReplacement.isUnchanged(existing, set(9 to "예전 메뉴"))).isFalse()
        assertThat(CoffeeChatTalkMenuReplacement.isUnchanged(emptyList(), set())).isFalse()
        // 올라와 있는 메뉴가 9개보다 적은 상태(손으로 고친 데이터)는 같은 문구를 보내도 다시 맞춘다.
        assertThat(CoffeeChatTalkMenuReplacement.isUnchanged(existing.filter { it.displayOrder != 9 }, set())).isFalse()
    }

    private fun set(contents: List<String> = (1..9).map { "메뉴$it" }): CoffeeChatTalkMenuSet = CoffeeChatTalkMenuSet.of(contents)

    /** "메뉴1" ~ "메뉴9" 에서 [replaced] 의 자리(1 부터)만 바꾼 세트. */
    private fun set(replaced: Pair<Int, String>): CoffeeChatTalkMenuSet = set((1..9).map { if (it == replaced.first) replaced.second else "메뉴$it" })

    private fun menu(
        id: Long,
        content: String,
        displayOrder: Int?,
    ): CoffeeChatTalkMenu = CoffeeChatTalkMenu(CoffeeChatTalkMenuId(id), CohortId(19), content, displayOrder)
}
