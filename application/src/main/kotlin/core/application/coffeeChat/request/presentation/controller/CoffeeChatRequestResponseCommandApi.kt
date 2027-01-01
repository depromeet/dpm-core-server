package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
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
interface CoffeeChatRequestResponseCommandApi {
    @Operation(
        summary = "받은 커피챗 신청 최초 열람 기록",
        description =
            "받은 회원이 신청 상세 화면을 실제로 열었을 때 호출한다. 응답 기한 안의 대기 신청을 처음 열었을 때만 열람 시각을 남기고 " +
                "신청한 회원의 알림함에 알림을 한 건 만든다(OS 푸시 없음). 여러 번 호출하거나 동시에 호출해도 알림은 한 번만 생기고 " +
                "열람 시각은 처음 값 그대로다. 이미 열람한 신청, 열람 전에 이미 끝난 신청(확정·거절·철회)에 호출하면 " +
                "아무것도 하지 않고 성공한다. 신청한 회원이 호출해도 아무것도 하지 않고 성공한다. " +
                "알림함의 읽음 처리와는 별개다. 알림을 읽어도 열람으로 기록되지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "기록했거나 기록할 것이 없음. HTTP 204 이며 응답 본문은 없다",
                content = [Content()],
            ),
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
                description =
                    "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님, " +
                        "MEMBER-404-04 요청을 처리하는 사이 내가 탈퇴·삭제됨",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "COFFEE_CHAT_REQUEST-409-07 아직 열람하지 않은 신청의 응답 기한이 지남",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun recordFirstView(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
    ): CustomResponse<Void>

    @Operation(
        summary = "받은 커피챗 신청 수락",
        description =
            "지금 회차의 응답자가 두 후보 일시 중 하나를 골라 일정을 확정한다. 확정되면 두 당사자의 알림함에 알림이 한 건씩 생기고" +
                "(OS 푸시도 함께 보낸다), 신청 상세에서 오픈채팅 링크를 볼 수 있게 된다. " +
                "조건: 응답 대기 중이고 응답 기한 안일 것, 고른 일시가 지금 회차의 후보이고 현재보다 뒤일 것, " +
                "두 당사자가 모두 현재 기수 활동 회원일 것, 두 당사자 중 누구에게도 같은 시작 시각에 확정된 커피챗이 없을 것. " +
                "상대가 지금 커피챗을 열어 두었는지와 가능한 시간은 다시 보지 않는다. " +
                "활성 기수가 없으면 이전 기수로 넘어가지 않고 404(COHORT-404-1) 를 반환한다. " +
                "활성 기수와 활동 자격, 일정 충돌은 이 요청에서만 검사한다. 신청 상세와 알림함의 availableActions 에 ACCEPT 가 있어도 " +
                "COHORT-404-1·MEMBER-404-04·409-11·409-12 로 거절될 수 있다. " +
                "이미 같은 후보로 확정된 신청에 다시 보내면 조건을 다시 검사하지 않고 지금 상태를 200 으로 그대로 돌려준다. " +
                "다른 후보로 보내면 409-08 이다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "확정됨(같은 후보로 다시 보낸 경우 포함)", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 필수값 누락·타입 오류·requestId 가 숫자가 아님, " +
                        "COFFEE_CHAT_REQUEST-400-02 일시 형식 오류(오프셋 없음 포함)",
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
                        "COFFEE_CHAT_REQUEST-403-01 당사자이지만 지금 회차의 응답자가 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description =
                    "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님, " +
                        "MEMBER-404-04 응답하는 내가 현재 기수 활동 회원이 아님(요청을 처리하는 사이 탈퇴·삭제된 경우 포함), " +
                        "COHORT-404-1 활성 기수가 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_REQUEST-409-07 응답 기한이 지남, " +
                        "COFFEE_CHAT_REQUEST-409-08 이미 처리된 신청(확정·거절·철회), " +
                        "COFFEE_CHAT_REQUEST-409-09 지금 회차의 후보가 아닌 일시, " +
                        "COFFEE_CHAT_REQUEST-409-10 이미 지난 후보 일시, " +
                        "COFFEE_CHAT_REQUEST-409-11 상대가 현재 기수 활동 회원이 아님, " +
                        "COFFEE_CHAT_REQUEST-409-12 두 당사자 중 한 명에게 같은 시작 시각의 확정된 커피챗이 있음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun accept(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
        request: CoffeeChatRequestAcceptRequest,
    ): CustomResponse<CoffeeChatRequestStateResponse>

    @Operation(
        summary = "받은 커피챗 신청 거절",
        description =
            "지금 회차의 응답자가 신청을 거절한다. 응답 대기 중이고 응답 기한 안이어야 한다. " +
                "사유는 저장만 하며 신청자에게 보여 주지 않는다. 어떤 응답과 알림에도 들어가지 않는다. " +
                "일정을 제안한 상대의 알림함에 거절 알림이 한 건 생긴다(OS 푸시도 함께 보낸다). " +
                "거절된 신청의 신청자는 거절 시각부터 7일 동안 같은 상대에게 다시 신청할 수 없다. " +
                "이미 거절한 신청에 다시 보내면 409-08 이다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "거절됨", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 필수값 누락·정의되지 않은 사유·requestId 가 숫자가 아님, " +
                        "COFFEE_CHAT_REQUEST-400-11 직접 입력 사유 글이 없거나 공백·300자 초과·저장할 수 없는 글자, " +
                        "또는 직접 입력이 아닌 사유에 사유 글을 보냄",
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
                        "COFFEE_CHAT_REQUEST-403-01 당사자이지만 지금 회차의 응답자가 아님",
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
                        "COFFEE_CHAT_REQUEST-409-08 이미 처리된 신청(확정·거절·철회)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun reject(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
        request: CoffeeChatRequestRejectRequest,
    ): CustomResponse<CoffeeChatRequestStateResponse>

    @Operation(
        summary = "보낸 커피챗 신청 철회",
        description =
            "신청한 회원이 응답을 받기 전에 신청을 거둔다. 응답 대기 중이고 응답 기한 안이어야 한다. " +
                "신청은 WITHDRAWN 상태가 되고 받은 회원의 알림함에 알림이 한 건 생긴다(OS 푸시 없음). " +
                "철회한 신청은 보낸 대기 신청 3건 한도에서 빠지고, 같은 상대에게 바로 다시 신청할 수 있다(7일 제한 없음). " +
                "이미 확정된 약속의 취소는 이 API 로 할 수 없다. 이미 철회한 신청에 다시 보내면 409-08 이다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "철회됨", useReturnTypeSchema = true),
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
                        "COFFEE_CHAT_REQUEST-403-02 당사자이지만 신청한 회원이 아님",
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
                        "COFFEE_CHAT_REQUEST-409-08 이미 처리된 신청(확정·거절·철회)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun withdraw(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
    ): CustomResponse<CoffeeChatRequestStateResponse>
}
