package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.response.CoffeeChatPastAppointmentsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUnmatchedRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUpcomingAppointmentsResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat My Request Query", description = "내 커피챗(예정된 약속·신청함·히스토리) 조회 API")
interface CoffeeChatMyRequestQueryApi {
    @Operation(
        summary = "예정된 커피챗 약속 목록 조회",
        description =
            "내가 신청했거나 받은 신청 중 일정이 확정됐고 약속 시작 시각이 아직 지나지 않은 것을 반환한다. " +
                "약속 시작 시각이 이른 순이며 같은 시각이면 신청 ID 가 작은 순이다. " +
                "totalCount 는 예정된 약속 전체의 수이며 페이지와 무관하다. " +
                "다음 페이지(더 늦게 시작하는 약속)는 응답의 nextCursor 를 cursor 로 그대로 보내 요청한다. " +
                "약속 시작 시각이 된 순간 이 목록에서 빠지고 만남 기록(GET /v1/coffee-chats/me/requests/history/met)으로 넘어간다. " +
                "확정된 약속의 당사자에게만 나가는 목록이라 openChatUrl 을 함께 준다. " +
                "상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 항목은 남는다. " +
                "상대 회원이 영구 삭제되면 그 회원과의 신청이 함께 지워져 이 목록과 건수에서 빠진다. " +
                "각 항목의 상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공. 없으면 0 과 빈 배열", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 size 가 1 ~ 50 밖이거나 숫자가 아님 / 해석할 수 없는 cursor",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰 없음) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "GLOBAL-403-01 read:member 권한 없음(현재 기수 역할 없음) / " +
                        "JWT-403-1 롤링페이퍼 외부인 토큰으로 호출(회원 전용 API)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getUpcomingAppointments(
        @Parameter(hidden = true) memberId: MemberId,
        // 타입과 기본값은 컨트롤러의 @RequestParam 에서 생성된다. schema 를 따로 적으면 그 값이 문서에서 빠진다.
        @Parameter(description = "이전 응답의 nextCursor. 첫 페이지는 생략한다")
        cursor: String?,
        @Parameter(description = "한 페이지 크기. 1 ~ 50, 생략하면 20")
        size: Int,
    ): CustomResponse<CoffeeChatUpcomingAppointmentsResponse>

    @Operation(
        summary = "신청함(응답을 기다리는 신청) 목록 조회",
        description =
            "내가 신청했거나 받은 신청 중 응답을 기다리는 것을 반환한다. 응답 기한이 지난 신청은 나오지 않고 " +
                "성사되지 않은 신청(GET /v1/coffee-chats/me/requests/history/unmatched)으로 넘어간다. " +
                "신청 시각이 늦은 순이며 같은 시각이면 신청 ID 가 큰 순이다. " +
                "direction 으로 전체·받음·보냄을 고른다. counts 는 고른 값과 무관하게 세 건수를 모두 주며 목록과 같은 기준으로 센다. " +
                "direction(처음 신청한 방향)과 currentResponder(지금 응답할 회원이 나인지)는 서로 다른 값이다. " +
                "남은 응답 기한은 currentRound.responseDueAt 으로 계산한다. " +
                "availableActions 는 신청 상세·알림함과 같은 판정이다. 내가 보낸 신청에는 신청 후 48시간이 된 때부터 " +
                "NUDGE(콕 찌르기, POST /v1/coffee-chats/requests/{requestId}/nudge)가 더해지고, 한 번 찌르면 빠진다. " +
                "viewedByReceiver 로 보낸 신청을 상대가 열어 봤는지 알 수 있다. 이 조회는 읽기만 하며 열람을 기록하지 않는다. " +
                "오픈채팅 링크와 거절 사유는 내려가지 않는다. " +
                "다음 페이지는 응답의 nextCursor 를 cursor 로 그대로 보내 요청한다. " +
                "페이지를 넘기는 사이에 응답·철회·기한 만료로 빠진 신청은 다음 페이지에 나오지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공. 없으면 건수 0 과 빈 배열", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 direction 이 ALL·RECEIVED·SENT 가 아님 / size 가 1 ~ 50 밖이거나 숫자가 아님 / " +
                        "해석할 수 없는 cursor",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰 없음) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "GLOBAL-403-01 read:member 권한 없음(현재 기수 역할 없음) / " +
                        "JWT-403-1 롤링페이퍼 외부인 토큰으로 호출(회원 전용 API)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getPendingRequests(
        @Parameter(hidden = true) memberId: MemberId,
        // 타입과 기본값은 컨트롤러의 @RequestParam 에서 생성된다. schema 를 따로 적으면 그 값이 문서에서 빠진다.
        @Parameter(description = "방향 필터. ALL: 전체, RECEIVED: 받은 신청, SENT: 보낸 신청. 생략하면 ALL")
        direction: CoffeeChatMyRequestDirectionFilter,
        @Parameter(description = "이전 응답의 nextCursor. 첫 페이지는 생략한다")
        cursor: String?,
        @Parameter(description = "한 페이지 크기. 1 ~ 50, 생략하면 20")
        size: Int,
    ): CustomResponse<CoffeeChatPendingRequestsResponse>

    @Operation(
        summary = "히스토리: 지난 커피챗 약속(만남 기록) 목록 조회",
        description =
            "내가 신청했거나 받은 신청 중 일정이 확정됐고 약속 시작 시각이 지난 것을 반환한다. " +
                "약속 시작 시각이 늦은 순이며 같은 시각이면 신청 ID 가 큰 순이다. " +
                "month(YYYY-MM, 한국 시간 기준)를 주면 그 달에 시작한 약속만 반환하고, 생략하면 전체를 반환한다. " +
                "달의 경계는 한국 시간 1일 00:00 이다. " +
                "metCount 는 만난 횟수로 month 와 무관한 전체 수이고, totalCount 는 조회 조건(month)에 맞는 수다. " +
                "거절·만료·철회된 신청은 여기에 나오지 않고 만난 횟수에도 들어가지 않는다. " +
                "약속 시작 시각이 지났는지만 본다. 실제로 만났는지, 약속이 끝났는지는 구분하지 않는다. " +
                "오픈채팅 링크는 내려가지 않는다. 상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 항목은 남는다. " +
                "상대 회원이 영구 삭제되면 그 회원과의 신청이 함께 지워져 목록과 만난 횟수에서 빠진다. " +
                "다음 페이지는 응답의 nextCursor 를 cursor 로 그대로 보내 요청한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공. 없으면 0 과 빈 배열", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 month 가 YYYY-MM 형식이 아니거나 1970-01 ~ 9998-12 밖 / " +
                        "size 가 1 ~ 50 밖이거나 숫자가 아님 / 해석할 수 없는 cursor",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰 없음) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "GLOBAL-403-01 read:member 권한 없음(현재 기수 역할 없음) / " +
                        "JWT-403-1 롤링페이퍼 외부인 토큰으로 호출(회원 전용 API)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getPastAppointments(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "조회할 달. YYYY-MM 형식이며 한국 시간 기준이다. 생략하거나 빈 값이면 전체", example = "2026-12")
        month: String?,
        @Parameter(description = "이전 응답의 nextCursor. 첫 페이지는 생략한다")
        cursor: String?,
        @Parameter(description = "한 페이지 크기. 1 ~ 50, 생략하면 20")
        size: Int,
    ): CustomResponse<CoffeeChatPastAppointmentsResponse>

    @Operation(
        summary = "히스토리: 성사되지 않은 신청 목록 조회",
        description =
            "내가 신청했거나 받은 신청 중 거절(REJECTED)·만료(EXPIRED)·철회(WITHDRAWN)로 끝난 것을 반환한다. " +
                "응답 기한이 지난 대기 신청도 만료로 들어온다. " +
                "끝난 시각(closedAt)이 늦은 순이며 같은 시각이면 신청 ID 가 큰 순이다. " +
                "closedAt 은 거절·철회는 그렇게 된 시각, 만료는 응답 기한이다. " +
                "누가 끝냈는지는 status 와 direction, currentResponder 로 구분한다: " +
                "REJECTED·EXPIRED 는 currentResponder 가 true 이면 내가 거절했거나 응답하지 않은 것이고 false 이면 상대다. " +
                "WITHDRAWN 은 direction 이 SENT 이면 내가 철회한 것이고 RECEIVED 이면 상대가 철회한 것이다. " +
                "거절 사유와 오픈채팅 링크는 내려가지 않는다. " +
                "reapplyAvailableAt 은 내가 보낸 신청이 거절·만료됐을 때만 내려간다. " +
                "totalCount 는 목록과 같은 기준의 전체 수이며 만난 횟수에는 들어가지 않는다. " +
                "다음 페이지는 응답의 nextCursor 를 cursor 로 그대로 보내 요청한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공. 없으면 0 과 빈 배열", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 size 가 1 ~ 50 밖이거나 숫자가 아님 / 해석할 수 없는 cursor",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰 없음) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "GLOBAL-403-01 read:member 권한 없음(현재 기수 역할 없음) / " +
                        "JWT-403-1 롤링페이퍼 외부인 토큰으로 호출(회원 전용 API)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getUnmatchedRequests(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "이전 응답의 nextCursor. 첫 페이지는 생략한다")
        cursor: String?,
        @Parameter(description = "한 페이지 크기. 1 ~ 50, 생략하면 20")
        size: Int,
    ): CustomResponse<CoffeeChatUnmatchedRequestsResponse>
}
