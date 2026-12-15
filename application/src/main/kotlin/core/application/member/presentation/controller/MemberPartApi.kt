package core.application.member.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.member.presentation.response.MemberPartsResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Member Part", description = "멤버 파트 API")
interface MemberPartApi {
    @ApiResponse(
        responseCode = "200",
        description = "파트 선택지 조회 성공",
        useReturnTypeSchema = true,
        content = [
            Content(
                mediaType = "application/json",
                examples = [
                    ExampleObject(
                        name = "파트 선택지 조회 성공 응답",
                        value = """
                            {
                                "status": "OK",
                                "message": "요청에 성공했습니다",
                                "code": "GLOBAL-200-01",
                                "data": {
                                    "parts": ["WEB", "SERVER", "DESIGN", "IOS", "ANDROID", "UNASSIGNED"]
                                }
                            }
                        """,
                    ),
                ],
            ),
        ],
    )
    @Operation(
        summary = "파트 선택지 조회 API",
        description =
            "회원 조회(read:member) 또는 출석 수정(update:attendance) 권한이 필요합니다. " +
                "회원 검색에 사용할 파트 필터 선택지를 조회합니다. 파라미터는 없습니다. " +
                "파트 정의 순서(WEB, SERVER, DESIGN, IOS, ANDROID) 뒤에 UNASSIGNED를 붙이며 전체(ALL) 선택지는 없습니다. " +
                "UNASSIGNED는 part가 null인 회원을 고르는 필터 값입니다.",
    )
    fun getParts(): CustomResponse<MemberPartsResponse>
}
