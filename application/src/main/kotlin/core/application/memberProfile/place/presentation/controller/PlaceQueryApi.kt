package core.application.memberProfile.place.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.place.presentation.response.PlacesResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.RequestParam

@Tag(name = "Place Search", description = "장소 검색 API")
interface PlaceQueryApi {
    @Operation(
        summary = "장소 검색",
        description = "키워드로 장소를 검색한다. 로그인 사용자만 호출 가능.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "검색 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "query 누락",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "429",
                description = "일일 쿼터 초과",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "502",
                description = "NCloud API 호출 실패",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun searchPlaces(
        @RequestParam query: String,
    ): CustomResponse<PlacesResponse>
}
