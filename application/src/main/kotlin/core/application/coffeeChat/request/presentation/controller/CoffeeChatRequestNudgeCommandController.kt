package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestStateResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatRequestNudgeCommandController(
    private val coffeeChatRequestNudgeService: CoffeeChatRequestNudgeService,
) : CoffeeChatRequestNudgeCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests/{requestId}/nudge")
    override fun nudge(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
    ): CustomResponse<CoffeeChatRequestStateResponse> =
        CustomResponse.ok(coffeeChatRequestNudgeService.nudge(memberId, CoffeeChatRequestId(requestId)))

    /** requestId 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
