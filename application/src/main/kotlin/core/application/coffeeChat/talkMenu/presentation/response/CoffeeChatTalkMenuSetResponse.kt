package core.application.coffeeChat.talkMenu.presentation.response

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.cohort.vo.CohortId
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "한 기수의 지금 토크 메뉴 세트 (운영진 관리용)")
data class CoffeeChatTalkMenuSetResponse(
    @field:Schema(description = "세트가 속한 기수의 ID(현재 활성 기수)", example = "19")
    val cohortId: Long,
    @field:Schema(description = "한 세트에 등록해야 하는 메뉴 개수", example = "9")
    val requiredCount: Int,
    @field:Schema(description = "지금 세트의 메뉴. 화면의 자리 순서대로다. 아직 등록하지 않았으면 빈 리스트")
    val menus: List<CoffeeChatTalkMenuResponse>,
) {
    companion object {
        fun of(
            cohortId: CohortId,
            activeMenus: List<CoffeeChatTalkMenu>,
        ): CoffeeChatTalkMenuSetResponse =
            CoffeeChatTalkMenuSetResponse(
                cohortId = cohortId.value,
                requiredCount = CoffeeChatTalkMenu.SET_SIZE,
                menus = activeMenus.sortedBy { it.displayOrder }.map(CoffeeChatTalkMenuResponse::from),
            )
    }
}

@Schema(description = "토크 메뉴 한 개")
data class CoffeeChatTalkMenuResponse(
    @field:Schema(description = "메뉴 ID. 문구가 같은 메뉴는 세트를 다시 등록해도 같은 ID 를 유지한다", example = "12")
    val menuId: Long,
    @field:Schema(description = "화면의 자리. 1 부터 시작한다", example = "1")
    val displayOrder: Int,
    @field:Schema(description = "메뉴 문구", example = "요즘 빠진 것")
    val content: String,
) {
    companion object {
        fun from(menu: CoffeeChatTalkMenu): CoffeeChatTalkMenuResponse =
            CoffeeChatTalkMenuResponse(
                menuId = menu.id.value,
                displayOrder = requireNotNull(menu.displayOrder),
                content = menu.content,
            )
    }
}
