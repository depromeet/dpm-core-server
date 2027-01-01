package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.memberProfile.presentation.request.BusinessCardVisibilityRequest
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Business Card Command", description = "내 명함 등록·수정·공개 설정 API")
interface BusinessCardCommandApi {
    @Operation(
        summary = "내 명함 저장 (등록·수정)",
        description =
            "요청 바디로 내 명함을 완전히 덮어쓴다. 처음 저장하면 등록되고, 이후에는 수정된다. " +
                "소속·소개는 null 로, 관심사는 빈 리스트로 보내 비울 수 있다. " +
                "소속 구분과 소속명은 서로 묶이지 않아 한쪽만 보내도 된다. " +
                "관심사는 보낸 순서대로 저장하고 기존 목록을 전부 교체한다. " +
                "소속명·소개·관심사의 앞뒤 공백은 제거하며, 소속명·소개가 공백뿐이면 비어 있는 것으로 저장한다. " +
                "이름·파트·기수·팀은 회원 활동 정보에서 가져오므로 이 API 로 바꿀 수 없고, " +
                "소셜 링크는 마이페이지 소셜뱃지 API 로 관리한다. " +
                "처음 등록한 명함은 공개이고, 이미 있는 명함의 공개 여부는 이 API 로 바뀌지 않는다. " +
                "다른 회원의 명함은 수정할 수 없다(로그인한 회원 본인의 명함만 저장된다).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "저장 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "BUSINESS_CARD-400-01 소속명이 너무 김 / " +
                        "BUSINESS_CARD-400-02 소개 300자 초과 / " +
                        "BUSINESS_CARD-400-03 관심사가 공백이거나 너무 김 / " +
                        "BUSINESS_CARD-400-04 관심사 중복 / " +
                        "BUSINESS_CARD-400-05 관심사 개수 초과 / " +
                        "GLOBAL-400-01 interests 누락 등 요청 형식 오류",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰이 없거나, 쿠키 토큰이 만료·무효) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료·무효이거나, 해제된 세션·삭제된 회원의 토큰(쿠키 포함)",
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
                description = "MEMBER-404-04 현재 기수 활동 회원이 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun saveMyBusinessCard(
        memberId: MemberId,
        request: BusinessCardSaveRequest,
    ): CustomResponse<MyBusinessCardResponse>

    @Operation(
        summary = "내 명함 공개 여부 변경",
        description =
            "내 명함을 다른 디퍼에게 보여 줄지 바꾼다. 비공개로 두면 다른 디퍼가 명함을 조회할 수 없고, " +
                "본인은 계속 조회·수정·미리보기를 할 수 있다. 같은 값을 다시 보내도 결과가 같다. " +
                "비공개로 바꾸면 열어 둔 커피챗도 함께 닫히고, 비공개인 동안에는 커피챗을 열 수 없다. " +
                "다시 공개해도 커피챗은 저절로 열리지 않는다. 이미 받은 신청과 확정된 약속은 그대로 유지된다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "변경 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 isPublic 이 없거나 null 이거나 JSON boolean 이 아님(숫자, 문자열 등)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰이 없거나, 쿠키 토큰이 만료·무효) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료·무효이거나, 해제된 세션·삭제된 회원의 토큰(쿠키 포함)",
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
                description = "BUSINESS_CARD-404-01 등록한 명함 없음 / MEMBER-404-04 현재 기수 활동 회원이 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun changeMyBusinessCardVisibility(
        memberId: MemberId,
        request: BusinessCardVisibilityRequest,
    ): CustomResponse<MyBusinessCardResponse>
}
