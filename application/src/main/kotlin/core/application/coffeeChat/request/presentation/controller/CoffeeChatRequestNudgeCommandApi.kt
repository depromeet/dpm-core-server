package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestStateResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Request Command", description = "커피챗 신청 API")
interface CoffeeChatRequestNudgeCommandApi {
    @Operation(
        summary = "보낸 커피챗 신청 콕 찌르기",
        description =
            "신청한 회원이 응답이 없는 상대에게 응답을 한 번 재촉한다. 응답 대기 중이고 응답 기한 안이며 " +
                "신청 후 48시간이 지난 신청에만 할 수 있고, 신청 한 건(회차)에 한 번만 할 수 있다. " +
                "응답할 회원의 알림함에 알림이 한 건 생긴다(OS 푸시 없음). 신청의 상태는 바뀌지 않는다. " +
                "찌를 수 있는지는 상세 조회·신청함·알림함의 availableActions 에 NUDGE 가 있는지로 알 수 있고, " +
                "찌른 뒤에는 NUDGE 가 빠진다. 아직 응답 대기 중인 신청에 다시 보내면 409-14 다. " +
                "그 사이 신청이 끝났으면 409-08, 응답 기한이 지났으면 409-07 이 먼저다. " +
                "찌른 뒤 24시간 동안은 서버가 자동으로 보내는 응답 리마인드가 나가지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "콕 찔렀음", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 requestId 가 숫자가 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "인증 필요. 인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)도 여기에 해당",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "회원 조회 권한(read:member) 없음. 현재 기수 역할이 없는 토큰(GLOBAL-403-01), " +
                        "COFFEE_CHAT_REQUEST-403-03 당사자이지만 신청한 회원이 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description =
                    "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님, " +
                        "MEMBER-404-04 요청을 처리하는 사이 내가 탈퇴·삭제됨",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_REQUEST-409-07 응답 기한이 지남, " +
                        "COFFEE_CHAT_REQUEST-409-08 이미 처리된 신청(확정·거절·철회), " +
                        "COFFEE_CHAT_REQUEST-409-13 신청 후 48시간이 지나지 않음, " +
                        "COFFEE_CHAT_REQUEST-409-14 이미 콕 찌른 신청",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun nudge(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", example = "31") requestId: Long,
    ): CustomResponse<CoffeeChatRequestStateResponse>
}
