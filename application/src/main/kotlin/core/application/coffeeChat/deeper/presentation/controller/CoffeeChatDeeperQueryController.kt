package core.application.coffeeChat.deeper.presentation.controller

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperCardResponse
import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperListResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatDeeperQueryController(
    private val coffeeChatDeeperQueryService: CoffeeChatDeeperQueryService,
) : CoffeeChatDeeperQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/deepers")
    override fun getOpenDeepers(
        @CurrentMemberId memberId: MemberId,
        @RequestParam(name = "part", required = false) part: MemberPart?,
        @RequestParam(name = "page", defaultValue = "1") page: Int,
        @RequestParam(name = "size", defaultValue = CoffeeChatDeeperQueryService.DEFAULT_SIZE.toString()) size: Int,
    ): CustomResponse<CoffeeChatDeeperListResponse> =
        CustomResponse.ok(coffeeChatDeeperQueryService.getOpenDeepers(memberId, part, page, size))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/deepers/{memberId}")
    override fun getDeeperCard(
        @CurrentMemberId viewerId: MemberId,
        @PathVariable(name = "memberId") memberId: MemberId,
    ): CustomResponse<CoffeeChatDeeperCardResponse> =
        CustomResponse.ok(coffeeChatDeeperQueryService.getDeeperCard(viewerId, memberId))

    /** part·page·size·memberId 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
