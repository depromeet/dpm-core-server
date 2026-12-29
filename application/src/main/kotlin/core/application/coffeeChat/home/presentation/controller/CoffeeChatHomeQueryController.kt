package core.application.coffeeChat.home.presentation.controller

import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeResponse
import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class CoffeeChatHomeQueryController(
    private val coffeeChatHomeQueryService: CoffeeChatHomeQueryService,
) : CoffeeChatHomeQueryApi {
    // 배너의 읽기 URL 이 담긴 응답이라 홈 배너 조회와 같이 no-store 를 붙인다.
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/home")
    override fun getHome(
        @CurrentMemberId memberId: MemberId,
        response: HttpServletResponse,
    ): CustomResponse<CoffeeChatHomeResponse> {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().headerValue)
        return CustomResponse.ok(coffeeChatHomeQueryService.getHome(memberId))
    }
}
