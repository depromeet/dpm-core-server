package core.application.coffeeChat.deeper.presentation.controller

import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperCardResponse
import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperListResponse
import core.application.common.exception.CustomResponse
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Deeper Query", description = "커피챗을 열어둔 디퍼 탐색 API")
interface CoffeeChatDeeperQueryApi {
    @Operation(
        summary = "커피챗을 열어둔 디퍼 목록 조회",
        description =
            "같은 기수에서 커피챗을 열어둔 디퍼를 본인을 빼고 반환한다. " +
                "대상은 현재 기수 활동 회원이면서 이번 기수 커피챗을 열어 두었고 명함을 등록한 회원이다. " +
                "커피챗을 닫으면 목록에서 빠지고 다시 열면 들어온다. 이전 기수에서 열어 둔 설정은 반영되지 않는다. " +
                "명함을 비공개로 둔 회원과 QA(@dpm.test) 계정은 목록과 전체 인원 수에 포함하지 않는다. " +
                "part 를 생략하면 전체를 디자인 → iOS → Android → 웹 → 서버 순으로 한 명씩 번갈아 반환하고, " +
                "인원이 소진된 파트는 건너뛴다. 파트가 없는(미배정) 회원은 다섯 파트의 순환이 모두 끝난 뒤에 회원 ID 순으로 이어진다. " +
                "part 를 주면 그 파트만 반환한다. 파트 안에서는 회원 ID 오름차순이다. " +
                "totalElements 는 같은 조건(전체 또는 고른 파트)의 전체 인원 수이고, 대상이 없으면 0 과 빈 리스트다. " +
                "페이지를 넘겨도 순서가 이어지지만, 넘기는 사이에 누군가 커피챗을 열거나 닫으면 " +
                "같은 회원이 두 번 보이거나 한 명이 빠질 수 있다(고정된 스냅샷을 만들지 않는다). " +
                "호출자는 현재 기수 활동 회원이어야 한다. 아니면 403 또는 404(MEMBER-404-04). " +
                "호출자가 명함을 등록하지 않았어도 조회할 수 있다. " +
                "활성 기수가 없으면 이전 기수의 목록으로 넘어가지 않고 404(COHORT-404-1) 를 반환한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 part 가 파트 이름이 아님 / page 가 1 미만 / size 가 1 ~ 100 밖 / 숫자가 아님",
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
                description = "MEMBER-404-04 호출자가 현재 기수 활동 회원이 아님 / COHORT-404-1 활성 기수가 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getOpenDeepers(
        memberId: MemberId,
        @Parameter(description = "파트 필터(DESIGN, IOS, ANDROID, WEB, SERVER). 생략하면 전체")
        part: MemberPart?,
        // 타입과 기본값은 컨트롤러의 @RequestParam 에서 생성된다. schema 를 따로 적으면 그 값이 문서에서 빠진다.
        @Parameter(description = "페이지 번호. 1부터 시작하고 생략하면 1")
        page: Int,
        @Parameter(description = "페이지 크기. 1 ~ 100, 생략하면 20")
        size: Int,
    ): CustomResponse<CoffeeChatDeeperListResponse>

    @Operation(
        summary = "디퍼의 명함과 커피챗 정보 조회",
        description =
            "디퍼 한 명의 명함, 커피챗 가능한 시간, 로그인한 회원이 지금 신청할 수 있는지를 한 번에 반환한다. " +
                "businessCard 는 디퍼 명함 조회(GET /v1/members/{memberId}/profile/business-card)와 같은 내용이고 " +
                "조회할 수 없는 경우의 응답도 같다. 대상이 현재 기수 활동 디퍼가 아니면 404(MEMBER-404-04), " +
                "명함을 등록하지 않았거나 비공개로 두었으면 404(BUSINESS_CARD-404-01). 본인 명함은 비공개여도 조회된다. " +
                "availableTimes 는 대상이 등록한 주간 가능한 시간(KST, HH:mm)이며 하루의 끝은 24:00 이다. " +
                "대상이 커피챗을 열어 두지 않았으면 빈 리스트다. " +
                "requestEligibility.requestable 이 false 면 blockReason 에 이유가 담긴다. " +
                "SELF(본인), REQUESTER_BUSINESS_CARD_NOT_REGISTERED(로그인한 회원이 명함을 등록하지 않음. " +
                "명함과 가능한 시간은 그대로 보이고 신청만 막힌다), " +
                "TARGET_CLOSED(상대가 열어 두지 않음), " +
                "TARGET_NOT_ELIGIBLE(상대가 현재 기수 활동 회원이 아니거나 명함을 등록하지 않았거나 비공개로 둠. " +
                "이 API 는 그런 대상을 404 로 응답하므로 신청 API 에서만 쓰인다). " +
                "판정 순서는 SELF → REQUESTER_BUSINESS_CARD_NOT_REGISTERED → TARGET_NOT_ELIGIBLE → TARGET_CLOSED 이고 " +
                "앞에서 걸리면 뒤는 보지 않는다. " +
                "로그인한 회원 본인이 커피챗을 닫아 두었는지는 신청 가능 여부와 무관하다. " +
                "보낸 대기 3건, 같은 상대 대기 중, 거절·만료 후 7일 이내 제한과 재신청 가능 시각은 신청 기능과 함께 추가되며, " +
                "그 전에는 이 제한을 판정하지 않고 reapplyAvailableAt 은 항상 null 이다. " +
                "본인 ID 로도 조회할 수 있다(blockReason 은 SELF). " +
                "호출자는 현재 기수 활동 회원이어야 한다. 아니면 403 또는 404(MEMBER-404-04). " +
                "호출자가 명함을 등록하지 않았어도 조회할 수 있다. " +
                "활성 기수가 없으면 이전 기수의 목록으로 넘어가지 않고 404(COHORT-404-1) 를 반환한다.",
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
                    "MEMBER-404-04 조회할 수 없는 디퍼이거나 호출자가 현재 기수 활동 회원이 아님 / " +
                        "BUSINESS_CARD-404-01 대상이 명함을 등록하지 않았거나 비공개로 둠 / COHORT-404-1 활성 기수가 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getDeeperCard(
        viewerId: MemberId,
        memberId: MemberId,
    ): CustomResponse<CoffeeChatDeeperCardResponse>
}
