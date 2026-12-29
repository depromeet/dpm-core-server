package core.application.coffeeChat.setting.presentation.controller

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class CoffeeChatSettingQueryController(
    private val coffeeChatSettingQueryService: CoffeeChatSettingQueryService,
) : CoffeeChatSettingQueryApi {
    @PreAuthorize("hasAuthority('read:member')")
    @GetMapping("/v1/coffee-chats/me/setting")
    override fun getMySetting(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<CoffeeChatSettingResponse> =
        CustomResponse.ok(coffeeChatSettingQueryService.getMySetting(memberId))
}
