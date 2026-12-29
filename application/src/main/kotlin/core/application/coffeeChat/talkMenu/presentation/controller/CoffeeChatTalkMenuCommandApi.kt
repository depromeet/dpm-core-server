package core.application.coffeeChat.talkMenu.presentation.controller

import core.application.coffeeChat.talkMenu.presentation.request.CoffeeChatTalkMenuSelectRequest
import core.application.coffeeChat.talkMenu.presentation.request.CoffeeChatTalkMenusReplaceRequest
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

@Tag(name = "Coffee Chat Talk Menu Command", description = "커피챗 토크 메뉴 선택·관리 API")
interface CoffeeChatTalkMenuCommandApi {
    @Operation(
        summary = "토크 메뉴 선택·해제",
        description =
            "약속의 토크 메뉴 하나를 고른 상태(selected=true) 또는 고르지 않은 상태(selected=false)로 만든다. " +
                "요청이 최종 상태를 말하므로 같은 요청을 여러 번 보내도 결과가 같다. " +
                "선택은 참여자마다 따로 저장한다. 내 요청은 상대의 선택을 바꾸지 않는다. " +
                "응답은 바뀐 뒤의 내 메뉴판이다(약속의 토크 메뉴판 조회와 같은 모양). " +
                "menuId 는 그 신청이 만들어진 기수의 지금 세트에 있는 메뉴여야 한다. " +
                "약속 시각이 지났는지는 보지 않는다. 확정된 신청이면 받는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "변경 성공(이미 그 상태였던 경우 포함)", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 requestId·menuId 가 숫자가 아님, selected 누락·null·boolean 이 아닌 값",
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
                description =
                    "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님, " +
                        "COFFEE_CHAT_TALK_MENU-404-01 없는 메뉴·다른 기수의 메뉴·세트에서 내려간 메뉴, " +
                        "MEMBER-404-04 요청한 회원이 처리 직전에 탈퇴함",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "COFFEE_CHAT_TALK_MENU-409-01 일정이 확정된 신청이 아님(대기·거절·만료·철회)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun changeSelection(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
        @Parameter(description = "토크 메뉴 ID", required = true) menuId: Long,
        request: CoffeeChatTalkMenuSelectRequest,
    ): CustomResponse<CoffeeChatTalkMenuBoardResponse>

    @Operation(
        summary = "토크 메뉴 세트 등록·교체 (운영진)",
        description =
            "현재 활성 기수의 토크 메뉴 세트를 보낸 목록으로 바꾼다. 처음 등록할 때도 이 API 를 쓴다. " +
                "기수는 요청으로 받지 않는다. 배열 순서가 화면의 자리 순서다. " +
                "메뉴와 참여자의 선택 기록은 지우지 않는다. 문구가 글자 그대로 같은 메뉴는 같은 menuId 를 유지하므로 " +
                "순서만 바꾸면 참여자의 선택이 그대로 따라간다. 문구를 고치거나 뺀 메뉴는 세트에서 내려가 " +
                "화면과 완료 수에서 빠지고, 고친 자리에는 아무도 고르지 않은 새 메뉴가 생긴다. " +
                "내려간 메뉴의 문구를 다시 넣으면 그 메뉴가 예전 선택 기록과 함께 다시 올라온다. " +
                "지금 세트와 문구·순서가 모두 같으면 아무것도 바꾸지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "등록·교체 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "필수 값 누락·형식 오류(GLOBAL-400-01), 메뉴 개수가 한 세트 개수와 다름(COFFEE_CHAT_TALK_MENU-400-01), " +
                        "문구 공백·길이 초과·줄바꿈 포함(COFFEE_CHAT_TALK_MENU-400-02), " +
                        "같은 문구 중복(COFFEE_CHAT_TALK_MENU-400-03)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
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
    fun replaceMenus(
        @Parameter(hidden = true) memberId: MemberId,
        request: CoffeeChatTalkMenusReplaceRequest,
    ): CustomResponse<CoffeeChatTalkMenuSetResponse>
}
