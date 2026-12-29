package core.application.coffeeChat.banner.presentation.controller

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.presentation.request.CoffeeChatBannerSaveRequest
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementResponse
import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 운영진 전용. 기존 운영진 관리 API(공지 등)와 같은 update:member 권한을 쓴다.
@RestController
class CoffeeChatBannerCommandController(
    private val coffeeChatBannerCommandService: CoffeeChatBannerCommandService,
) : CoffeeChatBannerCommandApi {
    @PreAuthorize("hasAuthority('update:member')")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/v1/coffee-chats/banners")
    override fun createBanner(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: CoffeeChatBannerSaveRequest,
    ): CustomResponse<CoffeeChatBannerManagementResponse> =
        CustomResponse.created(coffeeChatBannerCommandService.create(memberId, request.toCommand()))

    @PreAuthorize("hasAuthority('update:member')")
    @PutMapping("/v1/coffee-chats/banners/{bannerId}")
    override fun updateBanner(
        @CurrentMemberId memberId: MemberId,
        @PathVariable bannerId: CoffeeChatBannerId,
        @Valid @RequestBody request: CoffeeChatBannerSaveRequest,
    ): CustomResponse<CoffeeChatBannerManagementResponse> =
        CustomResponse.ok(coffeeChatBannerCommandService.update(memberId, bannerId, request.toCommand()))
}
