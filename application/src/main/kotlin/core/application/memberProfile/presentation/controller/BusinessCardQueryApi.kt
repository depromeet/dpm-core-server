package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Business Card Query", description = "명함 조회 API")
interface BusinessCardQueryApi {
    @Operation(
        summary = "내 명함 조회 (등록·수정 화면)",
        description =
            "로그인한 회원의 명함을 반환한다. 아직 등록하지 않았으면 registered=false 이고 " +
                "소속·소개는 null, 관심사는 빈 리스트다. " +
                "이름·기수·팀·파트는 회원 활동 정보에서, 소셜 링크는 마이페이지에 등록한 값에서 가져오며 " +
                "등록 여부와 관계없이 내려준다. " +
                "현재 기수 활동 회원이 아니면 404(MEMBER-404-04).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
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
    fun getMyBusinessCard(memberId: MemberId): CustomResponse<MyBusinessCardResponse>

    @Operation(
        summary = "내 명함 미리보기",
        description =
            "내 명함이 다른 디퍼에게 보이는 형태 그대로 반환한다(디퍼 명함 조회와 같은 응답). " +
                "비공개 명함도 본인은 미리 볼 수 있다. " +
                "명함을 아직 등록하지 않았으면 404(BUSINESS_CARD-404-01), " +
                "현재 기수 활동 회원이 아니면 404(MEMBER-404-04).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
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
    fun getMyBusinessCardPreview(memberId: MemberId): CustomResponse<BusinessCardResponse>

    @Operation(
        summary = "디퍼 명함 조회",
        description =
            "다른 디퍼의 명함을 반환한다. 조회하는 회원과 대상이 모두 지금 활성인 기수의 활동 디퍼" +
                "(ACTIVE·현재 기수 소속·역할 보유)여야 하고, " +
                "그 외(존재하지 않음·탈퇴·이전 기수만 소속 등)는 404(MEMBER-404-04). " +
                "활성 기수가 없으면 404(COHORT-404-1). " +
                "대상이 명함을 등록하지 않았거나 비공개로 두었으면 404(BUSINESS_CARD-404-01)이며 둘을 구분하지 않는다. " +
                "비어 있는 항목은 null 또는 빈 리스트이며, 소셜 링크는 대상이 마이페이지에 등록한 것만 내려준다. " +
                "본인 ID 로 조회하면 미리보기와 같다(비공개여도 보인다).",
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
                description =
                    "BUSINESS_CARD-404-01 등록하지 않았거나 비공개인 명함 / MEMBER-404-04 조회할 수 없는 디퍼 / " +
                        "COHORT-404-1 활성 기수 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getBusinessCard(
        viewerId: MemberId,
        memberId: MemberId,
    ): CustomResponse<BusinessCardResponse>
}
