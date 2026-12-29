package core.application.coffeeChat.talkMenu.presentation.controller

import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.coffeeChat.talkMenu.presentation.request.CoffeeChatTalkMenuSelectRequest
import core.application.coffeeChat.talkMenu.presentation.request.CoffeeChatTalkMenusReplaceRequest
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatTalkMenuCommandController(
    private val coffeeChatTalkMenuSelectionService: CoffeeChatTalkMenuSelectionService,
    private val coffeeChatTalkMenuCommandService: CoffeeChatTalkMenuCommandService,
) : CoffeeChatTalkMenuCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PutMapping("/v1/coffee-chats/requests/{requestId}/talk-menus/{menuId}")
    override fun changeSelection(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
        @PathVariable menuId: Long,
        @Valid @RequestBody request: CoffeeChatTalkMenuSelectRequest,
    ): CustomResponse<CoffeeChatTalkMenuBoardResponse> =
        CustomResponse.ok(
            coffeeChatTalkMenuSelectionService.changeSelection(
                memberId = memberId,
                requestId = CoffeeChatRequestId(requestId),
                menuId = CoffeeChatTalkMenuId(menuId),
                selected = request.selected ?: throw invalidInput(),
            ),
        )

    // 운영진 전용. 기존 운영진 관리 API(공지 등)와 같은 update:member 권한을 쓴다.
    @PreAuthorize("hasAuthority('update:member')")
    @PutMapping("/v1/coffee-chats/talk-menus/management")
    override fun replaceMenus(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: CoffeeChatTalkMenusReplaceRequest,
    ): CustomResponse<CoffeeChatTalkMenuSetResponse> {
        val contents = (request.menus ?: throw invalidInput()).map { it?.content ?: throw invalidInput() }
        return CustomResponse.ok(coffeeChatTalkMenuCommandService.replaceMenus(memberId, contents))
    }

    /** requestId, menuId 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)

    private fun invalidInput(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)
}
