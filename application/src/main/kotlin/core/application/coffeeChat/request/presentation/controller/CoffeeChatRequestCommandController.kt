package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestCreateRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestCreateResponse
import core.application.common.exception.CustomResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class CoffeeChatRequestCommandController(
    private val coffeeChatRequestCommandService: CoffeeChatRequestCommandService,
) : CoffeeChatRequestCommandApi {
    @PreAuthorize("hasAuthority('read:member')")
    @PostMapping("/v1/coffee-chats/requests")
    override fun create(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: CoffeeChatRequestCreateRequest,
    ): CustomResponse<CoffeeChatRequestCreateResponse> {
        val result = coffeeChatRequestCommandService.create(requesterId = memberId, request = request)
        // 새로 만들었으면 201, 같은 요청 키의 재전송이라 기존 신청을 돌려주면 200 이다.
        return if (result.created) CustomResponse.created(result.response) else CustomResponse.ok(result.response)
    }
}
