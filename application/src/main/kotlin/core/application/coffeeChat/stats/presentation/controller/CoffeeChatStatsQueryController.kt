package core.application.coffeeChat.stats.presentation.controller

import core.application.coffeeChat.stats.application.service.CoffeeChatStatsQueryService
import core.application.coffeeChat.stats.presentation.response.CoffeeChatStatsResponse
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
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
class CoffeeChatStatsQueryController(
    private val coffeeChatStatsQueryService: CoffeeChatStatsQueryService,
) : CoffeeChatStatsQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/members/{memberId}/profile/business-card/coffee-chat-stats")
    override fun getCoffeeChatStats(
        @CurrentMemberId viewerId: MemberId,
        @PathVariable(name = "memberId") memberId: MemberId,
    ): CustomResponse<CoffeeChatStatsResponse> =
        CustomResponse.ok(coffeeChatStatsQueryService.getStats(viewerId, memberId))

    /** 경로의 memberId 가 숫자가 아니거나 Long 범위를 벗어나면 500 이 아니라 400 으로 응답한다. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleTypeMismatch(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
