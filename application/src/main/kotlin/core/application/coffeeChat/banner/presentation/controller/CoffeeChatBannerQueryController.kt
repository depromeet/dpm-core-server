package core.application.coffeeChat.banner.presentation.controller

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementListResponse
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannersResponse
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
class CoffeeChatBannerQueryController(
    private val coffeeChatBannerQueryService: CoffeeChatBannerQueryService,
) : CoffeeChatBannerQueryApi {
    // 읽기 URL 이 담긴 응답은 캐시되지 않게 no-store 를 붙인다.
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/banners")
    override fun getHomeBanners(
        @CurrentMemberId memberId: MemberId,
        response: HttpServletResponse,
    ): CustomResponse<CoffeeChatBannersResponse> {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().headerValue)
        return CustomResponse.ok(coffeeChatBannerQueryService.getHomeBanners(memberId))
    }

    @PreAuthorize("hasAuthority('update:member')")
    @GetMapping("/v1/coffee-chats/banners/management")
    override fun getManagementBanners(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<CoffeeChatBannerManagementListResponse> =
        CustomResponse.ok(coffeeChatBannerQueryService.getManagementBanners(memberId))
}
