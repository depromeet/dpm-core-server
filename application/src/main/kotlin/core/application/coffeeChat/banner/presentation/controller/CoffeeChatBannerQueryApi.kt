package core.application.coffeeChat.banner.presentation.controller

import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementListResponse
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannersResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletResponse

@Tag(name = "Coffee Chat Banner Query", description = "커피챗 홈 배너 조회 API")
interface CoffeeChatBannerQueryApi {
    @Operation(
        summary = "커피챗 홈 배너 조회",
        description =
            "로그인한 회원의 현재 기수에서 지금 노출 중인 배너를 최대 3개 반환한다. " +
                "노출 기간은 시작 시각을 포함하고 종료 시각을 포함하지 않는다. " +
                "표시 순서가 작은 배너부터, 같으면 먼저 등록한 배너부터 준다. " +
                "링크가 https 가 아니거나 이미지를 읽을 수 없는 배너는 건너뛰고 다음 순서의 배너로 채운다. " +
                "이때 노출 중인 배너 중 앞 순서 12개까지만 확인한다. 그 안에서 3개를 채우지 못하면 모인 만큼만 반환하고, " +
                "13번째부터는 노출할 수 있는 배너가 있어도 포함하지 않는다. " +
                "현재 기수 역할이 없거나 활동이 정지·종료되어 조회 권한 검사에서 걸리면 403 이다. " +
                "권한 검사를 통과했더라도 노출 중인 배너가 없거나, 활성 기수가 없거나, " +
                "배너를 고르는 시점에 현재 기수 활동 회원이 아니면 빈 배열을 반환한다. " +
                "imageUrl 은 만료 시각이 있는 읽기 URL 이라 응답을 캐시하지 않는다.",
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
                    "회원 조회 권한(read:member) 없음(GLOBAL-403-01, 현재 기수 역할이 없거나 활동이 정지·종료됨), " +
                        "회원이 아닌 외부인 토큰(JWT-403-1)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getHomeBanners(
        memberId: MemberId,
        response: HttpServletResponse,
    ): CustomResponse<CoffeeChatBannersResponse>

    @Operation(
        summary = "커피챗 배너 관리 목록 조회 (운영진)",
        description =
            "현재 기수에 등록된 배너를 노출 전·노출 중·종료된 것까지 모두 반환한다. " +
                "표시 순서가 작은 배너부터, 같으면 먼저 등록한 배너부터 준다. " +
                "배너 이미지는 imageId 로 이미지 조회 API 를 호출해 읽는다.",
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
    fun getManagementBanners(memberId: MemberId): CustomResponse<CoffeeChatBannerManagementListResponse>
}
