package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.presentation.request.RollingPaperReportRequest
import core.application.rollingPaper.presentation.request.RollingPaperWriteRequest
import core.application.rollingPaper.presentation.response.RollingPaperWriteResponse
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Rolling Paper Command", description = "롤링페이퍼 작성·읽음·신고 API (명세 — 구현 전까지 501)")
interface RollingPaperCommandApi {
    @Operation(
        summary = "롤링페이퍼 작성",
        description =
            "상대 디퍼에게 작성한다. 같은 사람에게 여러 장 가능. requestKey 로 중복 전송을 막는다. 현재는 명세만 제공한다(501).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "작성 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "ROLLING_PAPER-400-01~03 내용·기간 오류"),
            ApiResponse(responseCode = "403", description = "ROLLING_PAPER-403-01 본인 작성 금지 / 권한 없음"),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-01 받는 사람 없음"),
            ApiResponse(
                responseCode = "409",
                description = "ROLLING_PAPER-409-01 같은 requestKey 재요청 (이미 전송됨 — FE는 성공 처리)",
            ),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun write(
        memberId: MemberId,
        request: RollingPaperWriteRequest,
    ): CustomResponse<RollingPaperWriteResponse>

    @Operation(summary = "받은 롤링페이퍼 일괄 읽음", description = "07 받은 탭 진입 시 안 읽은 메시지를 모두 읽음 처리. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "읽음 처리 성공 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun readAllReceived(memberId: MemberId): CustomResponse<Void>

    @Operation(
        summary = "롤링페이퍼 신고",
        description =
            "신고 사유 목록은 미정이라 임시 String. 본인이 쓴 글은 신고할 수 없다(FE에서 신고 버튼 숨김). 현재는 명세만 제공한다(501).",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "신고 접수 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "ROLLING_PAPER-403-02 본인이 쓴 글 신고 불가(FE에서 버튼 숨김) / 권한 없음",
            ),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-02 대상 롤링페이퍼 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun report(
        rollingPaperId: RollingPaperId,
        memberId: MemberId,
        request: RollingPaperReportRequest,
    ): CustomResponse<Void>
}
