package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestStateResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatRequestResponseCommandController(
    private val coffeeChatRequestResponseService: CoffeeChatRequestResponseService,
) : CoffeeChatRequestResponseCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests/{requestId}/view")
    override fun recordFirstView(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
    ): CustomResponse<Void> {
        coffeeChatRequestResponseService.recordFirstView(memberId, CoffeeChatRequestId(requestId))
        return CustomResponse.noContent()
    }

    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests/{requestId}/accept")
    override fun accept(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
        @Valid @RequestBody request: CoffeeChatRequestAcceptRequest,
    ): CustomResponse<CoffeeChatRequestStateResponse> =
        CustomResponse.ok(
            coffeeChatRequestResponseService.accept(memberId, CoffeeChatRequestId(requestId), request),
        )

    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests/{requestId}/reject")
    override fun reject(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
        @Valid @RequestBody request: CoffeeChatRequestRejectRequest,
    ): CustomResponse<CoffeeChatRequestStateResponse> =
        CustomResponse.ok(
            coffeeChatRequestResponseService.reject(memberId, CoffeeChatRequestId(requestId), request),
        )

    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests/{requestId}/withdraw")
    override fun withdraw(
        @CurrentMemberId memberId: MemberId,
        @PathVariable requestId: Long,
    ): CustomResponse<CoffeeChatRequestStateResponse> =
        CustomResponse.ok(coffeeChatRequestResponseService.withdraw(memberId, CoffeeChatRequestId(requestId)))

    /** requestId 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
