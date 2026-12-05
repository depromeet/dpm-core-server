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

@Tag(name = "Rolling Paper Query", description = "롤링페이퍼 조회 API (이벤트·받는 사람 목록 구현 완료, 나머지는 명세 스텁 501)")
interface RollingPaperQueryApi {
    @Operation(
        summary = "이벤트 기간·상태 조회 (비로그인 허용)",
        description =
            "홈 배너·작성 버튼 노출 판단용. 외부인 비로그인 홈(이벤트 메인)이 토큰 없이 쓰므로 인증이 필요 없다(회원 정보 없음). " +
                "status 는 저장하지 않고 요청 시점 서버 시각으로 계산한다([start, end)).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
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

    @Operation(
        summary = "보낼 수 있는 디퍼 목록",
        description =
            "현재 기수 롤페 대상 회원(ACTIVE·현재 기수 소속·현재 기수 역할 보유), 본인·QA 계정 제외. " +
                "정렬: 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순(팀 미배정은 맨 뒤). 검색·팀/파트 다중 필터는 FE. " +
                "teamNumber·part 가 null 이면 미배정. alreadyWritten 은 내가 이미 한 장이라도 쓴 사람(숨겨진/삭제된 글 제외, ‘작성함’ 표시).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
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
