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
                "호출자나 대상이 현재 기수 활동 디퍼가 아니면 404(MEMBER-404-04), 활성 기수가 없으면 404(COHORT-404-1), " +
                "대상이 명함을 등록하지 않았거나 비공개로 두었으면 404(BUSINESS_CARD-404-01)다. " +
                "본인 ID 로도 조회할 수 있고 본인 지표는 비공개여도 보인다(본인용 경로는 따로 없다).\n\n" +
                "response: 이 회원이 받은 신청의 응답 통계다. 수락과 거절을 모두 응답으로 센다(수락률이 아니다). " +
                "분모(settledRequestCount)는 응답한 신청과 응답 없이 응답 기한이 지난 신청의 합이고, " +
                "아직 기한이 남은 대기 신청과 응답 전에 신청자가 철회한 신청은 뺀다. " +
                "이번 기수만이 아니라 지금까지 받은 신청을 모두 센다. " +
                "분모가 0 이면 responseRate 는 null, 응답한 신청이 없으면 averageResponseSeconds 는 null 이다.\n\n" +
                "reviewKeywords: 이 회원이 상대였던 약속에서 다른 참여자가 쓴 만남 후기의 키워드 집계다. " +
                "노쇼 접수는 세지 않고, 그 약속의 후기 작성 기간이 끝난 뒤부터 센다. " +
                "기수와 무관하게 지금까지 받은 후기를 모두 누적한다. " +
                "서로 다른 작성자가 3명 이상일 때만 공개한다(같은 사람이 여러 건을 써도 1명이다). 모자라면 reviewCount, " +
                "writerCount 는 null, keywords 는 빈 리스트다. " +
                "작성자가 0명, 1명, 2명일 때의 값이 모두 같아 후기가 없는지 공개되지 않은 것인지는 구분되지 않는다.\n\n" +
                "QA 계정(가입 이메일이 @dpm.test)이 보낸 신청과 쓴 후기는 response, reviewKeywords 모두에서 뺀다. " +
                "신청하거나 후기를 쓸 때의 계정으로 판정하므로 그 계정이 나중에 탈퇴해도 값은 바뀌지 않는다.\n\n" +
                "summary 는 아직 만들지 않아 항상 null 이다. 한 줄 후기의 건수와 작성자 수는 내려가지 않는다.\n\n" +
                "응답에는 집계 값만 있다. 개별 후기, 한 줄 후기 본문, 작성자, 개별 약속, 노쇼 건수는 내려가지 않는다.",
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
            ApiResponse(
                responseCode = "404",
                description =
                    "BUSINESS_CARD-404-01 대상이 명함을 등록하지 않았거나 비공개로 둠 / " +
                        "MEMBER-404-04 조회할 수 없는 디퍼이거나 호출자가 현재 기수 활동 회원이 아님 / COHORT-404-1 활성 기수가 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getCoffeeChatStats(
        viewerId: MemberId,
        memberId: MemberId,
    ): CustomResponse<CoffeeChatStatsResponse>
}
