package core.application.coffeeChat.setting.presentation.controller

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimesReplaceRequest
import core.application.coffeeChat.setting.presentation.request.CoffeeChatOpenUpdateRequest
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class CoffeeChatSettingCommandController(
    private val coffeeChatSettingCommandService: CoffeeChatSettingCommandService,
) : CoffeeChatSettingCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PatchMapping("/v1/coffee-chats/me/setting/open")
    override fun changeOpen(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: CoffeeChatOpenUpdateRequest,
    ): CustomResponse<CoffeeChatSettingResponse> =
        CustomResponse.ok(
            coffeeChatSettingCommandService.changeOpen(
                memberId = memberId,
                isOpen = request.isOpen ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT),
            ),
        )

    @PreAuthorize("hasAuthority('read:member')")
    @PutMapping("/v1/coffee-chats/me/setting/available-times")
    override fun replaceAvailableTimes(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: CoffeeChatAvailableTimesReplaceRequest,
    ): CustomResponse<CoffeeChatAvailableTimesReplaceResponse> =
        CustomResponse.ok(
            coffeeChatSettingCommandService.replaceAvailableTimes(
                memberId = memberId,
                items = request.availableTimes ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT),
                isOpen = request.isOpen,
            ),
        )
}
