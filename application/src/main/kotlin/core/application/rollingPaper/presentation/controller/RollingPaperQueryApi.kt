package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.presentation.response.MemberRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.application.rollingPaper.presentation.response.RollingPaperSummaryResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Rolling Paper Query", description = "롤링페이퍼 조회 API (명세 — 구현 전까지 501)")
interface RollingPaperQueryApi {
    @Operation(summary = "이벤트 기간·상태 조회", description = "홈 배너·작성 버튼 노출 판단용. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getEvent(): CustomResponse<RollingPaperEventResponse>

    @Operation(summary = "내 롤링페이퍼 요약", description = "'내 롤링페이퍼 {n}', 받은/보낸 탭 숫자. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getMySummary(memberId: MemberId): CustomResponse<RollingPaperSummaryResponse>

    @Operation(summary = "보낼 수 있는 디퍼 목록", description = "본인·QA 계정 제외, 이름순. 검색·필터는 FE. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getRecipients(memberId: MemberId): CustomResponse<RollingPaperRecipientsResponse>

    @Operation(summary = "특정 디퍼가 받은 롤링페이퍼", description = "04 디퍼 페이지. viewFor 마스킹 적용. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getMemberRollingPapers(
        targetMemberId: MemberId,
        memberId: MemberId,
    ): CustomResponse<MemberRollingPapersResponse>

    @Operation(summary = "내가 받은 롤링페이퍼 목록", description = "07 받은 탭. 최신순. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getMyReceived(memberId: MemberId): CustomResponse<MyReceivedRollingPapersResponse>

    @Operation(summary = "내가 보낸 롤링페이퍼 목록", description = "07 보낸 탭. 최신순. 현재는 명세만 제공한다(501).")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "501", description = "ROLLING_PAPER-501-01: 명세만 제공하는 스텁 (데이터 변경 없음)"),
        ],
    )
    fun getMySent(memberId: MemberId): CustomResponse<MySentRollingPapersResponse>
}
