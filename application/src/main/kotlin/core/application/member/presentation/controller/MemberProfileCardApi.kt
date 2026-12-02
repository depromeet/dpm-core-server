package core.application.member.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.member.presentation.response.MemberProfileCardResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Member Profile Card", description = "디퍼 프로필 카드 조회 (04 디퍼 마이페이지 상단)")
interface MemberProfileCardApi {
    @Operation(
        summary = "디퍼 프로필 카드 조회",
        description =
            "현재 기수 활동 디퍼(ACTIVE·현재 기수 소속·역할 보유)의 프로필만 조회된다. " +
                "그 외(존재하지 않음·탈퇴·이전 기수만 소속·타입 미배정 등)는 404(MEMBER-404-04). " +
                "롤페 받는 사람 목록과 같은 대상 기준이라 목록에 뜬 사람은 여기서 404 가 나지 않는다. " +
                "teamNumber·part 가 null 이면 미배정. 본인·QA 조회도 가능.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "404", description = "MEMBER-404-04 조회할 수 없는 디퍼(현재 기수 활동 회원이 아님)"),
        ],
    )
    fun getProfile(memberId: MemberId): CustomResponse<MemberProfileCardResponse>
}
