package core.application.coffeeChat.talkMenu.presentation.controller

import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatTalkMenuQueryController(
    private val coffeeChatTalkMenuQueryService: CoffeeChatTalkMenuQueryService,
) : CoffeeChatTalkMenuQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/requests/{requestId}/talk-menus")
    override fun getBoard(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
    ): CustomResponse<CoffeeChatTalkMenuBoardResponse> =
        CustomResponse.ok(coffeeChatTalkMenuQueryService.getBoard(memberId, CoffeeChatRequestId(requestId)))

    // 운영진 전용. 기존 운영진 관리 API(공지 등)와 같은 update:member 권한을 쓴다.
    @PreAuthorize("hasAuthority('update:member')")
    @GetMapping("/v1/coffee-chats/talk-menus/management")
    override fun getManagementMenus(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<CoffeeChatTalkMenuSetResponse> =
        CustomResponse.ok(coffeeChatTalkMenuQueryService.getManagementMenus(memberId))

    /** requestId 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
