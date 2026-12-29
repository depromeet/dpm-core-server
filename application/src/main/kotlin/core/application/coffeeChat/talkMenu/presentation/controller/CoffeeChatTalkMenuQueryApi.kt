package core.application.coffeeChat.talkMenu.presentation.controller

import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Talk Menu Query", description = "커피챗 토크 메뉴 조회 API")
interface CoffeeChatTalkMenuQueryApi {
    @Operation(
        summary = "약속의 토크 메뉴판 조회",
        description =
            "일정이 확정된 신청(약속)의 토크 메뉴판을 조회한다. 신청한 회원과 받은 회원만 볼 수 있고, " +
                "그 밖의 회원에게는 없는 신청과 같은 404 로 응답한다. " +
                "menus 는 그 신청이 만들어진 기수의 지금 세트이고 displayOrder 순서다. " +
                "selected·selectedCount·completed 는 요청한 회원 본인의 선택만 반영한다. 상대가 고른 메뉴는 내려가지 않는다. " +
                "다시 들어와도 이전에 고른 상태가 그대로 내려간다. " +
                "completed 는 한 세트를 모두 골랐을 때 true 다. " +
                "약속 시각이 지났는지는 보지 않는다. 확정된 신청이면 조회된다.",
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
            ApiResponse(
                responseCode = "409",
                description = "COFFEE_CHAT_TALK_MENU-409-01 일정이 확정된 신청이 아님(대기·거절·만료·철회)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getBoard(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
    ): CustomResponse<CoffeeChatTalkMenuBoardResponse>

    @Operation(
        summary = "토크 메뉴 세트 조회 (운영진)",
        description =
            "현재 활성 기수의 지금 토크 메뉴 세트를 조회한다. 기수는 요청으로 받지 않는다. " +
                "아직 등록하지 않았으면 menus 가 빈 리스트다. 세트에서 내려간 예전 메뉴는 내려가지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description = "로그인하지 않음(GLOBAL-401-01), 유효하지 않은 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "현재 활성 기수의 운영진 권한(update:member) 없음(GLOBAL-403-01). " +
                        "활성 기수가 없을 때도 기수에 소속된 회원은 유효한 역할이 없어 이 403 이 먼저 나온다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description =
                    "COHORT-404-1 현재 활성 기수 없음. 요청이 들어올 때 이미 활성 기수가 없었다면 기수에 소속된 운영진은 " +
                        "권한 검사에서 403 으로 끝나므로, 그 검사를 통과한 계정(기수 소속이 없는 전역 MASTER)에게만 보인다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getManagementMenus(
        @Parameter(hidden = true) memberId: MemberId,
    ): CustomResponse<CoffeeChatTalkMenuSetResponse>
}
