package core.application.memberProfile.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.presentation.request.SocialBadgesReplaceRequest
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Social Badge Command", description = "본인 소셜뱃지 수정·삭제 API")
interface SocialBadgeCommandApi {
    @Operation(
        summary = "본인 소셜뱃지 세트 교체",
        description =
            "요청 바디의 badges 리스트로 기존 소셜뱃지를 완전히 덮어쓴다. " +
                "빈 리스트를 전달하면 모든 소셜뱃지가 삭제된다. " +
                "같은 type 이 중복되면 409 를 반환한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "교체 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "url 공백·빈 문자열·2048자 초과",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "동일 type 중복",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun replaceMyBadges(
        memberId: MemberId,
        request: SocialBadgesReplaceRequest,
    ): CustomResponse<SocialBadgesResponse>

    @Operation(
        summary = "본인 소셜뱃지 특정 타입 삭제",
        description = "지정한 type 의 소셜뱃지를 삭제한다. 해당 type 이 없으면 404 를 반환한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "삭제 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "삭제 대상 소셜뱃지 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun deleteMyBadgeByType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): CustomResponse<Nothing>
}
