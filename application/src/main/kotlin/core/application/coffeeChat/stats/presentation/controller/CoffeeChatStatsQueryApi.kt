package core.application.coffeeChat.stats.presentation.controller

import core.application.coffeeChat.stats.presentation.response.CoffeeChatStatsResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Stats Query", description = "명함의 커피챗 지표 조회 API")
interface CoffeeChatStatsQueryApi {
    @Operation(
        summary = "디퍼 명함의 커피챗 지표 조회",
        description =
            "디퍼 한 명의 명함에 붙이는 커피챗 지표를 조회 시점에 집계해 반환한다. " +
                "조회 대상과 권한은 디퍼 명함 조회(GET /v1/members/{memberId}/profile/business-card)와 같다. " +
                "현재 기수 활동 디퍼가 아니면 404(MEMBER-404-04), 대상이지만 명함을 등록하지 않았으면 " +
                "404(BUSINESS_CARD-404-01)다. 본인 ID 로도 조회할 수 있다(본인용 경로는 따로 없다).\n\n" +
                "response: 이 회원이 받은 신청의 응답 통계다. 수락과 거절을 모두 응답으로 센다(수락률이 아니다). " +
                "분모(settledRequestCount)는 응답한 신청과 응답 없이 응답 기한이 지난 신청의 합이고, " +
                "아직 기한이 남은 대기 신청과 응답 전에 신청자가 철회한 신청은 뺀다. " +
                "이번 기수만이 아니라 지금까지 받은 신청을 모두 센다. " +
                "분모가 0 이면 responseRate 는 null, 응답한 신청이 없으면 averageResponseSeconds 는 null 이다.\n\n" +
                "reviewKeywords: 이 회원이 상대였던 약속에서 다른 참여자가 쓴 만남 후기의 키워드 집계다. " +
                "노쇼 접수는 세지 않고, 그 약속의 후기 작성 기간이 끝난 뒤부터 센다. " +
                "기수와 무관하게 지금까지 받은 후기를 모두 누적한다. " +
                "서로 다른 작성자가 3명 이상일 때만 공개한다(같은 사람이 여러 건을 써도 1명이다). 모자라면 reviewCount, " +
                "writerCount 는 null, keywords 는 빈 리스트이고 summarySource 의 값도 null 이다. " +
                "작성자가 0명, 1명, 2명일 때의 값이 모두 같아 후기가 없는지 공개되지 않은 것인지는 구분되지 않는다.\n\n" +
                "상대의 가입 이메일이 @dpm.test 인 QA 계정이면 그 신청과 후기는 response, reviewKeywords, summarySource " +
                "모두에서 뺀다. QA 계정끼리 신청하고 후기를 써도 값은 바뀌지 않는다.\n\n" +
                "summary 는 아직 만들지 않아 항상 null 이다. summarySource 는 요약의 재료가 될 한 줄 후기의 수만 준다.\n\n" +
                "응답에는 집계 값만 있다. 개별 후기, 한 줄 후기 본문, 작성자, 개별 약속, 노쇼 건수는 내려가지 않는다. " +
                "이 경로는 로그인 회원 ID 를 쓰지 않아, 토큰 없이 호출하면 401 이 아니라 403(GLOBAL-403-01)이다 " +
                "(디퍼 명함 조회와 같다).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 memberId 가 숫자가 아니거나 범위를 벗어남",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "GLOBAL-403-01 로그인하지 않았거나(토큰 없음) read:member 권한 없음(현재 기수 역할 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "BUSINESS_CARD-404-01 등록한 명함 없음 / MEMBER-404-04 조회할 수 없는 디퍼",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getCoffeeChatStats(memberId: MemberId): CustomResponse<CoffeeChatStatsResponse>
}
