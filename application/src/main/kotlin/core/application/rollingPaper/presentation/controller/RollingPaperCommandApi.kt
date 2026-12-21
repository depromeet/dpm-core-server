package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.presentation.request.RollingPaperGiftCreateRequest
import core.application.rollingPaper.presentation.request.RollingPaperReportRequest
import core.application.rollingPaper.presentation.request.RollingPaperWriteRequest
import core.application.rollingPaper.presentation.response.RollingPaperGiftResponse
import core.application.rollingPaper.presentation.response.RollingPaperInviteResponse
import core.application.rollingPaper.presentation.response.RollingPaperWriteResponse
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.ExampleObject
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.parameters.RequestBody
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse

@Tag(
    name = "Rolling Paper Command",
    description = "롤링페이퍼 작성·초대링크·읽음·신고·탈퇴 API",
)
interface RollingPaperCommandApi {
    @Operation(
        summary = "롤링페이퍼 작성 — 받는 사람 목록에서",
        description =
            "현재 기수 디퍼가 다른 디퍼에게 쓴다. 받는 사람은 경로의 memberId. 작성자도 현재 기수 디퍼여야 한다. " +
                "같은 사람에게 여러 장 쓸 수 있다. 내용은 200자 이내·공백만은 불가. requestKey 로 중복 전송을 막는다.",
        requestBody =
            RequestBody(
                description = "작성 요청",
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = RollingPaperWriteRequest::class),
                        examples = [ExampleObject(name = "작성 예시", value = WRITE_EXAMPLE)],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "작성 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "ROLLING_PAPER-400-01~03 내용 공백·초과·작성 기간 아님"),
            ApiResponse(
                responseCode = "403",
                description = "ROLLING_PAPER-403-01 본인에게 작성 / 403-03 작성자가 현재 기수 디퍼가 아님",
            ),
            ApiResponse(
                responseCode = "404",
                description = "ROLLING_PAPER-404-01 받는 사람이 현재 기수 롤페 대상이 아님(없음·탈퇴·미소속·역할 없음 등)",
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "ROLLING_PAPER-409-01 같은 requestKey 재요청(이미 전송됨 — FE는 성공 처리) / " +
                        "409-02 참여자 생성 동시 충돌(같은 requestKey 로 잠시 후 재시도)",
            ),
        ],
    )
    fun writeToMember(
        targetMemberId: MemberId,
        memberId: MemberId,
        request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse>

    @Operation(
        summary = "롤링페이퍼 작성 — 초대링크로",
        description =
            "로그인한 누구나(비디퍼·외부인 포함) 초대링크 주인에게 쓴다. 받는 사람은 경로의 slug(초대링크 주소에서 옴). " +
                "주인이 PENDING·OB 등 비디퍼여도 받을 수 있고, 탈퇴·삭제된 주인이면 404. " +
                "내용은 200자 이내·공백만은 불가. requestKey 로 중복 전송을 막는다.",
        requestBody =
            RequestBody(
                description = "작성 요청",
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = RollingPaperWriteRequest::class),
                        examples = [ExampleObject(name = "작성 예시", value = WRITE_EXAMPLE)],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "작성 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "ROLLING_PAPER-400-01~03 내용 공백·초과·작성 기간 아님"),
            ApiResponse(responseCode = "403", description = "ROLLING_PAPER-403-01 초대링크 주인이 본인"),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-03 유효하지 않은 초대링크(형식 오류·없음·주인 탈퇴·삭제)"),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-01 같은 requestKey 재요청 / 409-02 참여자 생성 동시 충돌(잠시 후 재시도)",
            ),
        ],
    )
    fun writeViaInvite(
        slug: String,
        principal: RollingPaperPrincipal,
        request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse>

    @Operation(
        summary = "롤링페이퍼 작성 — 이어서 답장",
        description =
            "로그인한 누구나(외부인 포함) 내가 받은 글에 답장한다. 경로의 rollingPaperId 는 받은 목록의 글 id. " +
                "받는 사람은 그 글을 보낸 사람으로 자동 지정된다. 내가 받은(현재 기수) 글이 아니면 400. 내용은 200자 이내·공백만은 불가.",
        requestBody =
            RequestBody(
                description = "작성 요청",
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = RollingPaperWriteRequest::class),
                        examples = [ExampleObject(name = "작성 예시", value = WRITE_EXAMPLE)],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "작성 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "ROLLING_PAPER-400-01~03 내용·기간 / " +
                        "400-05 답장할 수 없는 글(없음·삭제·내가 받은 글 아님·이전 기수 글·원래 글을 보낸 사람이 탈퇴·삭제)",
            ),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-01 같은 requestKey 재요청 / 409-02 참여자 생성 동시 충돌(잠시 후 재시도)",
            ),
        ],
    )
    fun writeReply(
        rollingPaperId: RollingPaperId,
        principal: RollingPaperPrincipal,
        request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse>

    @Operation(
        summary = "내 초대링크 발급",
        description =
            "로그인한 누구나(외부인 포함) 자신의 초대링크 slug 를 발급받는다. 여러 번 호출해도 같은 slug. " +
                "작성과 동일하게 이벤트 진행 중(OPEN)에만 허용한다. 응답은 slug 뿐이고, FE 가 롤페 웹 초대 주소에 이 slug 를 붙여 만든다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "발급 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "ROLLING_PAPER-400-03 작성 기간(OPEN)이 아님"),
            ApiResponse(responseCode = "409", description = "ROLLING_PAPER-409-02 참여자 생성 동시 충돌(잠시 후 재시도)"),
        ],
    )
    fun createMyInvite(principal: RollingPaperPrincipal): CustomResponse<RollingPaperInviteResponse>

    @Operation(
        summary = "받은 롤링페이퍼 한 장 읽음",
        description = "받은 롤페 상세 진입 시 호출한다. 보낸 롤페 상세에서는 호출하지 않는다. 멱등(여러 번 호출해도 결과 동일).",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "읽음 처리(멱등, data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "ROLLING_PAPER-404-02 내가 받은 글이 아님·없음·삭제(구분하지 않음)",
            ),
        ],
    )
    fun markRead(
        rollingPaperId: RollingPaperId,
        principal: RollingPaperPrincipal,
    ): CustomResponse<Void>

    @Operation(
        summary = "롤링페이퍼 신고",
        description =
            "내가 내용을 볼 수 있는 롤페 중 내가 쓴 글이 아닌 것만 신고할 수 있다(받은 사람=전부, 제3자=공개글만, 보낸 사람=불가). " +
                "사유가 ETC(기타)면 detail 필수(공백 불가·100자 이내). 이벤트 종료 후에도 신고할 수 있다. 같은 글은 1회만.",
        requestBody =
            RequestBody(
                description = "신고 요청",
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = RollingPaperReportRequest::class),
                        examples = [
                            ExampleObject(name = "일반 사유", value = """{"reason": "SPAM"}"""),
                            ExampleObject(name = "기타(직접 입력)", value = """{"reason": "ETC", "detail": "욕설이 담겨 있어요"}"""),
                        ],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "신고 접수 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "400",
                description = "ROLLING_PAPER-400-06 신고 사유 형식 오류(ETC 인데 detail 공백·100자 초과)",
            ),
            ApiResponse(responseCode = "403", description = "ROLLING_PAPER-403-02 본인이 쓴 글은 신고할 수 없음"),
            ApiResponse(
                responseCode = "404",
                description = "ROLLING_PAPER-404-02 대상 롤페 없음·삭제·볼 수 없음(남의 비공개 글. 있는지 알려주지 않음)",
            ),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-03 이미 신고함 / 409-02 참여자 동시 생성 충돌(잠시 후 재시도)",
            ),
        ],
    )
    fun report(
        rollingPaperId: RollingPaperId,
        principal: RollingPaperPrincipal,
        request: RollingPaperReportRequest,
    ): CustomResponse<Void>

    @Operation(
        summary = "외부인 탈퇴",
        description =
            "외부인 계정과 세션, 초대 링크, 받은 글을 영구 삭제한다. 보낸 글은 작성자 정보 없이 남는다. " +
                "같은 카카오 계정으로 재가입하면 새 외부인 계정으로 시작한다. " +
                "외부인 토큰이 아닌 경우(디퍼 회원 등) 404.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "탈퇴 성공 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "ROLLING_PAPER-404-05 외부인 계정 없음 또는 외부인 토큰이 아님",
                content = [
                    Content(
                        mediaType = "application/json",
                        examples = [
                            ExampleObject(
                                name = "외부인 계정 없음·디퍼 토큰",
                                value = WITHDRAW_NOT_FOUND_EXAMPLE,
                            ),
                        ],
                    ),
                ],
            ),
        ],
    )
    fun withdrawExternalMember(
        principal: RollingPaperPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): CustomResponse<Void>

    @Operation(
        summary = "롤페와 함께 초대장 — 만들기",
        description =
            "받는 사람을 모른 채 롤페를 먼저 쓰고 링크로 공유한다. 링크(token)를 발급하고 DRAFT 로 저장하며, 이때는 보낸 탭에 보이지 않는다(확정 전). " +
                "같은 (보낸 사람, requestKey) 재요청이면 저장된 같은 giftId·token 을 201 로 돌려준다(멱등).",
        requestBody =
            RequestBody(
                description = "만들기 요청",
                content = [
                    Content(
                        mediaType = "application/json",
                        schema = Schema(implementation = RollingPaperGiftCreateRequest::class),
                        examples = [ExampleObject(name = "만들기 예시", value = GIFT_CREATE_EXAMPLE)],
                    ),
                ],
            ),
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "발급 성공(DRAFT 저장, 보낸 탭 미표시)", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "ROLLING_PAPER-400-01~02 내용 공백·초과 / 400-03 작성 기간 아님 / " +
                        "400-07 받는 사람 이름 형식 오류(1~10자·줄바꿈·공백만 불가)",
            ),
            ApiResponse(responseCode = "401", description = "로그인하지 않음"),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-02 참여자 생성 또는 링크(token) 발급이 동시에 겹침(같은 requestKey 로 잠시 후 재시도)",
            ),
        ],
    )
    fun createGift(
        principal: RollingPaperPrincipal,
        request: RollingPaperGiftCreateRequest,
    ): CustomResponse<RollingPaperGiftResponse>

    @Operation(
        summary = "롤페와 함께 초대장 — 확정",
        description =
            "공유창을 닫은 뒤 대기 화면에서 '확인했어요'(또는 뒤로가기)를 누를 때 호출한다. DRAFT 를 SENT 로 바꾸고, 이때부터 보낸 탭에 '대기 중'으로 표시된다. " +
                "이미 확정·받힘이면 그대로 204(멱등). 보낸 본인만 호출할 수 있고, 남의 링크·없는 링크는 404-06. 기간 검사는 하지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "확정 처리(멱등, data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(responseCode = "401", description = "로그인하지 않음"),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-06 유효하지 않은 롤링페이퍼 링크(형식 오류·없음·남의 링크)"),
        ],
    )
    fun confirmGift(
        @Parameter(description = "링크의 token(소문자+숫자 16자)") token: String,
        principal: RollingPaperPrincipal,
    ): CustomResponse<Void>

    @Operation(
        summary = "롤페와 함께 초대장 — 받기",
        description =
            "링크로 로그인한 사람(보낸 본인 제외)이 롤페를 받아 자신에게 연결한다. 먼저 받은 사람이 주인이 된다. 이미 내가 받은 링크면 같은 rollingPaperId 를 반환한다. " +
                "받은 롤페는 받은 목록에 일반 롤페로 나타난다(작성 시각은 보낸 사람이 쓴 시각). 답장·신고 가능. " +
                "공유만 하고 '완료'를 안 누른(DRAFT) 링크도 받을 수 있다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "받기 성공(내 롤페로 생성)", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "ROLLING_PAPER-400-03 이벤트 기간이 아님"),
            ApiResponse(responseCode = "401", description = "로그인하지 않음"),
            ApiResponse(responseCode = "403", description = "ROLLING_PAPER-403-04 본인이 보낸 링크는 받을 수 없음"),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-06 유효하지 않은 롤링페이퍼 링크"),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-02 참여자 생성 동시 충돌 / 409-04 이미 다른 사람이 받음",
            ),
        ],
    )
    fun claimGift(
        @Parameter(description = "링크의 token(소문자+숫자 16자)") token: String,
        principal: RollingPaperPrincipal,
    ): CustomResponse<RollingPaperWriteResponse>

    @Operation(
        summary = "롤페와 함께 초대장 — 보낸 목록에서 대기 중 롤페 지우기",
        description =
            "보낸 목록의 대기 중(pendingRollingPapers) 롤페를 목록에서만 숨긴다. " +
                "롤페와 링크는 유지되어 이미 공유했다면 친구는 그대로 받을 수 있고, 받으면 rollingPapers 에 다시 나타난다. " +
                "보낸 본인만 호출할 수 있다. 이미 숨긴 롤페면 그대로 204.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "숨김 처리(멱등, data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(responseCode = "401", description = "로그인하지 않음"),
            ApiResponse(
                responseCode = "404",
                description = "ROLLING_PAPER-404-06 유효하지 않은 롤링페이퍼 링크(없음·남의 롤페)",
            ),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-04 이미 친구가 받은 롤페(일반 보낸 롤페라 지울 수 없음)",
            ),
        ],
    )
    fun hidePendingGift(
        @Parameter(description = "pendingRollingPapers 항목의 giftId") giftId: Long,
        principal: RollingPaperPrincipal,
    ): CustomResponse<Void>

    companion object {
        private const val WITHDRAW_NOT_FOUND_EXAMPLE = """
            {
              "status": "NOT_FOUND",
              "message": "외부인 계정을 찾을 수 없습니다",
              "code": "ROLLING_PAPER-404-05"
            }
            """

        // 작성 3경로(목록·초대링크·답장) 공통 요청 예시
        private const val WRITE_EXAMPLE = """
            {
              "stationery": "HOLLY",
              "content": "메리 크리스마스! 한 해 고생 많았어요.",
              "visibility": "PUBLIC",
              "requestKey": "11111111-1111-1111-1111-111111111111"
            }
            """

        // 롤페와 함께 초대장 — 만들기 요청 예시
        private const val GIFT_CREATE_EXAMPLE = """
            {
              "recipientName": "홍길동",
              "stationery": "HOLLY",
              "content": "메리 크리스마스! 한 해 고생 많았어요.",
              "visibility": "PUBLIC",
              "requestKey": "11111111-1111-1111-1111-111111111111"
            }
            """
    }
}
