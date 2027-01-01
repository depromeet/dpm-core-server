package core.domain.coffeeChat.talkMenu.service

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuSet

/**
 * 한 기수의 메뉴 세트를 새 세트로 바꿀 때 메뉴마다 무엇을 할지 정한다.
 *
 * 메뉴는 지우지 않는다. 새 세트의 문구와 글자 그대로 같은 메뉴가 그 기수에 이미 있으면(세트에서 내려간 메뉴 포함)
 * 그 메뉴를 그 자리에 다시 쓰고, 없으면 새로 만든다. 새 세트에 없는 메뉴는 세트에서 내려간다.
 * - 순서만 바꾸면 메뉴 ID 와 선택 기록이 그대로 따라간다.
 * - 문구를 고친 자리는 새 메뉴가 되고, 이전 메뉴와 그 선택 기록은 남는다. 이전 문구로 되돌리면 그 메뉴가 다시 올라온다.
 */
object CoffeeChatTalkMenuReplacement {
    /** 새 세트의 한 자리. [reuse] 가 있으면 그 메뉴를 이 자리에 놓고, 없으면 [content] 로 새 메뉴를 만든다. */
    data class Slot(
        val displayOrder: Int,
        val content: String,
        val reuse: CoffeeChatTalkMenuId?,
    )

    /**
     * @param existing 그 기수의 모든 메뉴(세트에서 내려간 메뉴 포함)
     * @return 자리 순서(1 부터)대로의 계획
     */
    fun plan(
        existing: List<CoffeeChatTalkMenu>,
        next: CoffeeChatTalkMenuSet,
    ): List<Slot> {
        // 같은 문구가 여러 행이면(손으로 넣은 행 등) 지금 올라와 있는 메뉴, 그다음 먼저 만들어진 메뉴를 쓴다.
        val byContent =
            existing
                .sortedWith(compareBy<CoffeeChatTalkMenu>({ !it.isActive }, { it.id.value }))
                .groupBy { it.content }
                .mapValues { it.value.first().id }
        return next.contents.mapIndexed { index, content ->
            Slot(displayOrder = index + 1, content = content, reuse = byContent[content])
        }
    }

    /** 지금 올라와 있는 세트가 [next] 와 문구·순서까지 같은지. 같으면 바꿀 것이 없다. */
    fun isUnchanged(
        existing: List<CoffeeChatTalkMenu>,
        next: CoffeeChatTalkMenuSet,
    ): Boolean {
        val active = existing.filter { it.isActive }.sortedBy { it.displayOrder }
        return active.map { it.displayOrder } == next.contents.indices.map { it + 1 } &&
            active.map { it.content } == next.contents
    }
}
