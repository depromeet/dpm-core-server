package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Social Badge Query", description = "본인 소셜뱃지 조회 API")
interface SocialBadgeQueryApi {
    @Operation(
        summary = "본인 소셜뱃지 조회",
        description =
            "로그인한 멤버가 가진 모든 링크를 반환한다. 정렬은 SocialBadgeType enum 선언 순서 " +
                "(GITHUB → LINKEDIN → BEHANCE → INSTAGRAM → NOTION → GENERAL). " +
                "GENERAL 은 일반 링크로 멤버당 여러 개 반환될 수 있다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getMySocialBadges(memberId: MemberId): CustomResponse<SocialBadgesResponse>
}
