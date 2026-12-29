package core.application.coffeeChat.banner.presentation.controller

import core.application.coffeeChat.banner.presentation.request.CoffeeChatBannerSaveRequest
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementResponse
import core.application.common.exception.CustomResponse
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Banner Command", description = "커피챗 홈 배너 관리 API (운영진)")
interface CoffeeChatBannerCommandApi {
    @Operation(
        summary = "커피챗 배너 등록 (운영진)",
        description =
            "현재 기수의 홈 배너를 등록한다. 기수는 요청으로 받지 않고 현재 활성 기수로 정한다. " +
                "imageId 는 이미지 업로드 API 로 본인이 올린 이미지여야 한다. " +
                "linkUrl 은 https 주소만 받고, startAt 은 endAt 보다 빨라야 한다. " +
                "노출 기간은 startAt 을 포함하고 endAt 을 포함하지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "등록 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "필수 값 누락·형식 오류(GLOBAL-400-01), 문구 공백·255자 초과(COFFEE_CHAT_BANNER-400-01), " +
                        "https 가 아닌 링크·2048자 초과·범위 밖 포트(COFFEE_CHAT_BANNER-400-02), " +
                        "시작 시각이 종료 시각과 같거나 늦음·받을 수 없는 범위의 시각(COFFEE_CHAT_BANNER-400-03), " +
                        "없는 이미지·본인이 올리지 않은 이미지(COFFEE_CHAT_BANNER-400-04)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "로그인하지 않음(GLOBAL-401-01), 유효하지 않은 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "현재 활성 기수의 운영진 권한 없음(GLOBAL-403-01), 회원이 아닌 외부인 토큰(JWT-403-1)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "현재 활성 기수 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun createBanner(
        memberId: MemberId,
        request: CoffeeChatBannerSaveRequest,
    ): CustomResponse<CoffeeChatBannerManagementResponse>

    @Operation(
        summary = "커피챗 배너 수정 (운영진)",
        description =
            "현재 기수의 배너를 요청 내용으로 모두 바꾼다. 노출을 끝내려면 endAt 을 앞당긴다. " +
                "이미지를 바꿀 때는 본인이 올린 이미지여야 하고, 기존 이미지를 그대로 두면 확인하지 않는다. " +
                "다른 기수의 배너는 없는 배너와 같이 404 를 반환한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "수정 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "등록과 같은 입력 오류, 숫자가 아닌 bannerId(GLOBAL-400-01)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "로그인하지 않음(GLOBAL-401-01), 유효하지 않은 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "현재 활성 기수의 운영진 권한 없음(GLOBAL-403-01), 회원이 아닌 외부인 토큰(JWT-403-1)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "없는 배너이거나 다른 기수의 배너(COFFEE_CHAT_BANNER-404-01), 현재 활성 기수 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateBanner(
        memberId: MemberId,
        bannerId: CoffeeChatBannerId,
        request: CoffeeChatBannerSaveRequest,
    ): CustomResponse<CoffeeChatBannerManagementResponse>
}
