package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.response.CoffeeChatPastAppointmentsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUnmatchedRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUpcomingAppointmentsResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class CoffeeChatMyRequestQueryController(
    private val coffeeChatMyRequestQueryService: CoffeeChatMyRequestQueryService,
) : CoffeeChatMyRequestQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/requests/upcoming")
    override fun getUpcomingAppointments(
        @CurrentMemberId memberId: MemberId,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false, defaultValue = DEFAULT_PAGE_SIZE) size: Int,
    ): CustomResponse<CoffeeChatUpcomingAppointmentsResponse> =
        CustomResponse.ok(coffeeChatMyRequestQueryService.getUpcomingAppointments(memberId, cursor, size))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/requests/pending")
    override fun getPendingRequests(
        @CurrentMemberId memberId: MemberId,
        @RequestParam(required = false, defaultValue = "ALL") direction: CoffeeChatMyRequestDirectionFilter,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false, defaultValue = DEFAULT_PAGE_SIZE) size: Int,
    ): CustomResponse<CoffeeChatPendingRequestsResponse> =
        CustomResponse.ok(coffeeChatMyRequestQueryService.getPendingRequests(memberId, direction, cursor, size))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/requests/history/met")
    override fun getPastAppointments(
        @CurrentMemberId memberId: MemberId,
        @RequestParam(required = false) month: String?,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false, defaultValue = DEFAULT_PAGE_SIZE) size: Int,
    ): CustomResponse<CoffeeChatPastAppointmentsResponse> =
        CustomResponse.ok(coffeeChatMyRequestQueryService.getPastAppointments(memberId, month, cursor, size))

    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/requests/history/unmatched")
    override fun getUnmatchedRequests(
        @CurrentMemberId memberId: MemberId,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false, defaultValue = DEFAULT_PAGE_SIZE) size: Int,
    ): CustomResponse<CoffeeChatUnmatchedRequestsResponse> =
        CustomResponse.ok(coffeeChatMyRequestQueryService.getUnmatchedRequests(memberId, cursor, size))

    /** direction·size 의 형식이 틀리면 500 이 아니라 400 으로 응답한다. 범위·커서·month 오류와 같은 코드다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)

    companion object {
        private const val DEFAULT_PAGE_SIZE = "20"
    }
}
