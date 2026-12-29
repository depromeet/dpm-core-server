package core.application.coffeeChat.review.presentation.controller

import core.application.coffeeChat.review.presentation.response.CoffeeChatReviewStatusResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Review Query", description = "커피챗 후기 조회 API")
interface CoffeeChatReviewQueryApi {
    @Operation(
        summary = "약속 한 건의 후기 작성 상태 조회",
        description =
            "일정이 확정된 커피챗 한 건에서 나와 상대의 후기 작성 상태를 조회한다. 신청한 회원과 받은 회원만 볼 수 있고, " +
                "그 밖의 회원에게는 없는 신청과 같은 404 로 응답한다. " +
                "작성 기간은 약속 일시의 KST 날짜 다음 날 00:00 KST(writableFrom)부터 KST 달력으로 이틀 뒤 00:00 KST" +
                "(writableUntil) 직전까지다. " +
                "myReview 와 counterpartReview 의 status 는 서로 독립이다. NOT_WRITTEN 은 아직 쓰지 않음(작성 기간 전 포함), " +
                "WRITTEN 은 작성 완료(노쇼 접수 포함), EXPIRED 는 쓰지 않은 채 기한이 지남이다. " +
                "myReview 에는 내가 쓴 내용(종류·키워드·한 줄 후기)과 작성 시각이 함께 내려간다. " +
                "counterpartReview 에는 상태와 작성 시각만 내려간다. 상대가 쓴 내용(만남 여부·키워드·한 줄 후기)은 " +
                "어떤 경우에도 내려가지 않는다. " +
                "writable 은 지금 내가 쓸 수 있는지다. 작성 요청에서 서버가 작성 여부와 기한을 다시 판정한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 requestId 가 숫자가 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description =
                    "인증 필요. 인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)도 여기에 해당",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "회원 조회 권한(read:member) 없음. 현재 기수 역할이 없는 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "COFFEE_CHAT_REVIEW-409-01 일정이 확정된 신청이 아님(대기·거절·만료·철회)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getStatus(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
    ): CustomResponse<CoffeeChatReviewStatusResponse>
}
