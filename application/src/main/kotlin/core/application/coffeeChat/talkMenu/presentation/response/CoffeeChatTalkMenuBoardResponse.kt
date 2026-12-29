package core.application.coffeeChat.talkMenu.presentation.response

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenuBoard
import io.swagger.v3.oas.annotations.media.Schema

/**
 * 약속 한 건의 토크 메뉴판. 조회한 회원 본인의 선택만 담는다. 상대가 고른 메뉴는 어떤 필드에도 없다.
 */
@Schema(description = "약속 한 건의 토크 메뉴판. 선택 상태와 수는 요청한 회원 본인의 것이다")
data class CoffeeChatTalkMenuBoardResponse(
    @field:Schema(description = "신청(약속) ID", example = "31")
    val requestId: Long,
    @field:Schema(description = "그 약속이 속한 기수의 지금 메뉴 세트. 화면의 자리 순서대로다. 세트가 등록되지 않은 기수면 빈 리스트")
    val menus: List<CoffeeChatTalkMenuBoardItemResponse>,
    @field:Schema(description = "내가 고른 메뉴 수. menus 에 있는 메뉴만 센다", example = "4")
    val selectedCount: Int,
    @field:Schema(description = "menus 의 개수", example = "9")
    val totalCount: Int,
    @field:Schema(description = "한 세트의 메뉴를 모두 골랐으면 true. 세트가 등록되지 않은 기수에서는 false")
    val completed: Boolean,
) {
    companion object {
        fun of(
            requestId: CoffeeChatRequestId,
            board: CoffeeChatTalkMenuBoard,
        ): CoffeeChatTalkMenuBoardResponse =
            CoffeeChatTalkMenuBoardResponse(
                requestId = requestId.value,
                menus = board.items.map(CoffeeChatTalkMenuBoardItemResponse::from),
                selectedCount = board.selectedCount,
                totalCount = board.totalCount,
                completed = board.completed,
            )
    }
}

@Schema(description = "토크 메뉴판의 메뉴 한 개")
data class CoffeeChatTalkMenuBoardItemResponse(
    @field:Schema(description = "메뉴 ID. 선택·해제 요청의 경로에 쓴다", example = "12")
    val menuId: Long,
    @field:Schema(description = "화면의 자리. 1 부터 시작한다", example = "1")
    val displayOrder: Int,
    @field:Schema(description = "메뉴 문구", example = "요즘 빠진 것")
    val content: String,
    @field:Schema(description = "내가 이 약속에서 고른 메뉴이면 true")
    val selected: Boolean,
) {
    companion object {
        fun from(item: CoffeeChatTalkMenuBoard.Item): CoffeeChatTalkMenuBoardItemResponse =
            CoffeeChatTalkMenuBoardItemResponse(
                menuId = item.menu.id.value,
                displayOrder = requireNotNull(item.menu.displayOrder),
                content = item.menu.content,
                selected = item.selected,
            )
    }
}
