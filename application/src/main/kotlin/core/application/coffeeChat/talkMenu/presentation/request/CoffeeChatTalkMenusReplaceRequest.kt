package core.application.coffeeChat.talkMenu.presentation.request

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull

@Schema(description = "토크 메뉴 세트 등록·교체 요청. 보낸 목록이 현재 기수의 새 세트가 된다")
data class CoffeeChatTalkMenusReplaceRequest(
    @field:NotNull(message = "menus 는 필수입니다")
    @field:Valid
    @field:Schema(
        description =
            "새 세트의 메뉴. 정확히 ${CoffeeChatTalkMenu.SET_SIZE}개이고, " +
                "배열 순서가 화면의 자리 순서(1 ~ ${CoffeeChatTalkMenu.SET_SIZE})다",
    )
    val menus: List<CoffeeChatTalkMenuContentRequest?>?,
)

@Schema(description = "토크 메뉴 한 개의 내용")
data class CoffeeChatTalkMenuContentRequest(
    @field:NotNull(message = "content 는 필수입니다")
    @field:Schema(
        description =
            "메뉴 문구. 앞뒤 공백을 떼고 저장한다. " +
                "1자 이상 ${CoffeeChatTalkMenu.MAX_CONTENT_LENGTH}자 이하이고 줄바꿈을 넣을 수 없다",
        example = "요즘 빠진 것",
    )
    val content: String?,
)
