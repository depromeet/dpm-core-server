package core.application.coffeeChat.setting.presentation.controller

import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Setting Query", description = "본인 커피챗 설정 조회 API")
interface CoffeeChatSettingQueryApi {
    @Operation(
        summary = "본인 커피챗 설정 조회",
        description =
            "로그인한 멤버의 커피챗 열어두기 값과 가능한 시간 줄 목록을 반환한다. " +
                "설정을 저장한 적이 없으면 isOpen 은 false, availableTimes 는 빈 목록이다. " +
                "가능한 시간은 저장한 순서대로 반환되고, 한 줄은 요일 여러 개와 시작·끝 시각(KST, HH:mm), 선택 메모로 이루어진다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getMySetting(memberId: MemberId): CustomResponse<CoffeeChatSettingResponse>
}
