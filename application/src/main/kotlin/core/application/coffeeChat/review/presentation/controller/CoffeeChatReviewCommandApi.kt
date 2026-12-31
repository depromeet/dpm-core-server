package core.application.coffeeChat.review.presentation.controller

import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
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

@Tag(name = "Coffee Chat Review Command", description = "커피챗 후기 API")
interface CoffeeChatReviewCommandApi {
    @Operation(
        summary = "커피챗 후기 작성·노쇼 접수",
        description =
            "일정이 확정된 커피챗의 참여자가 상대에 대한 후기를 쓰거나(type = MET) 상대가 오지 않았다고 접수한다" +
                "(type = NO_SHOW). 약속과 작성자마다 한 번만 쓸 수 있고, 쓴 뒤에는 고치거나 지울 수 없다. " +
                "작성 기간은 약속 일시의 KST 날짜 다음 날 00:00 KST 부터 KST 달력으로 이틀이다" +
                "(작성 상태 조회의 writableFrom 이상 writableUntil 미만). 기간 전이면 409-02, 기한이 지났으면 409-03 이다. " +
                "지난 알림이나 딥링크로 들어온 요청도 서버가 작성 여부와 기한을 다시 판정한다. " +
                "MET 은 키워드 1개 이상이 필수이고 한 줄 후기는 선택이다. NO_SHOW 는 키워드와 한 줄 후기 없이 접수만 한다. " +
                "노쇼 접수만으로 상대의 지표가 바뀌거나 제재되지 않는다. " +
                "이미 쓴 약속에 다시 보내면(같은 내용의 재전송 포함) 409-04 이고 처음 쓴 내용이 그대로 남는다. " +
                "상대에게 알림은 가지 않는다. 응답은 작성 뒤의 내 작성 상태이며 상대가 후기를 썼는지는 들어가지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "작성됨(노쇼 접수 포함)", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 type 누락·정의되지 않은 type 또는 키워드·타입 오류·requestId 가 숫자가 아님, " +
                        "COFFEE_CHAT_REVIEW-400-01 MET 인데 키워드가 없거나 같은 키워드를 두 번 보냄, " +
                        "COFFEE_CHAT_REVIEW-400-02 한 줄 후기가 비었거나 공백·300자 초과·저장할 수 없는 글자, " +
                        "COFFEE_CHAT_REVIEW-400-03 NO_SHOW 에 키워드나 한 줄 후기를 보냄",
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
                description =
                    "COFFEE_CHAT_REQUEST-404-02 신청이 없거나 내가 당사자가 아님, " +
                        "MEMBER-404-04 요청을 처리하는 사이 내가 탈퇴·삭제됨",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_REVIEW-409-01 일정이 확정된 신청이 아님(대기·거절·만료·철회), " +
                        "COFFEE_CHAT_REVIEW-409-02 작성 기간 전, " +
                        "COFFEE_CHAT_REVIEW-409-03 작성 기한이 지남, " +
                        "COFFEE_CHAT_REVIEW-409-04 이미 작성함",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun write(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "신청 ID", required = true) requestId: Long,
        request: CoffeeChatReviewWriteRequest,
    ): CustomResponse<CoffeeChatReviewStatusResponse>
}
