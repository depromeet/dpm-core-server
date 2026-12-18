package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.presentation.request.SocialBadgesReplaceRequest
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Social Badge Command", description = "본인 소셜뱃지 수정 API")
interface SocialBadgeCommandApi {
    @Operation(
        summary = "본인 소셜뱃지 세트 교체",
        description =
            "요청 바디의 badges 리스트로 기존 링크를 완전히 덮어쓴다. " +
                "빈 리스트를 전달하면 모든 링크가 삭제된다. " +
                "GENERAL 을 제외한 소셜 타입(GITHUB/LINKEDIN/BEHANCE/INSTAGRAM/NOTION) 은 멤버당 1개로 제한되며, " +
                "요청 바디 안에 같은 소셜 타입이 둘 이상 들어오면 409 를 반환한다. " +
                "GENERAL 은 일반 링크로 요청에 여러 개 넣어도 모두 저장된다. " +
                "전체 리스트는 최대 5개까지 보낼 수 있고 초과하면 400 을 반환한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "교체 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "url 공백·빈 문자열·2048자 초과, 또는 badges 5개 초과",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "동일 소셜 타입 중복 (GENERAL 제외)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun replaceMyBadges(
        memberId: MemberId,
        request: SocialBadgesReplaceRequest,
    ): CustomResponse<SocialBadgesResponse>
}
