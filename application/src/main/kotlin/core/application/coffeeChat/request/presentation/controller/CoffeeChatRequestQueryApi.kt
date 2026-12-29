package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestDetailResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Request Query", description = "커피챗 신청 조회 API")
interface CoffeeChatRequestQueryApi {
    @Operation(
        summary = "커피챗 신청 상세 조회",
        description =
            "신청 한 건을 조회한다. 신청한 회원과 받은 회원만 볼 수 있고, 그 밖의 회원에게는 없는 신청과 같은 404 로 응답한다. " +
                "응답은 조회한 회원 기준이다: direction(내가 보낸 신청인지 받은 신청인지), currentResponder(지금 회차에 응답할 회원이 나인지), " +
                "availableActions(지금 할 수 있는 행동), counterpart(상대). " +
                "status 는 응답 기한이 지난 대기 신청을 EXPIRED 로 내려준다. " +
                "availableActions 는 신청의 상태·회차·후보 일시와 찌른 기록 기준이다. 수락할 때 서버가 두 사람의 활동 자격과 " +
                "확정 일정 충돌을 다시 검사하므로 ACCEPT 가 있어도 수락이 409-11·409-12 로 거절될 수 있다. " +
                "openChatUrl 은 일정이 확정된 상태에서만 내려가고, 거절 사유는 어떤 경우에도 내려가지 않는다. " +
                "reapplyAvailableAt 은 내가 보낸 신청이 거절·만료됐을 때만 내려간다. " +
                "이 조회는 읽기만 한다. 받은 회원이 신청을 처음 열어 봤다는 기록과 신청자 알림은 " +
                "화면이 실제로 열렸을 때 POST /v1/coffee-chats/requests/{requestId}/view 를 따로 호출해야 남는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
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
                description = "회원 조회 권한(read:member) 없음. 현재 기수 역할이 없는 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getDetail(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
    ): CustomResponse<CoffeeChatRequestDetailResponse>
}
