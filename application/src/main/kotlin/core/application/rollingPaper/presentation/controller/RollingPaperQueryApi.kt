package core.application.rollingPaper.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersResponse
import core.application.rollingPaper.presentation.response.MyReceivedRollingPapersV2Response
import core.application.rollingPaper.presentation.response.MyRollingPaperResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersResponse
import core.application.rollingPaper.presentation.response.MySentRollingPapersV2Response
import core.application.rollingPaper.presentation.response.RollingPaperEventResponse
import core.application.rollingPaper.presentation.response.RollingPaperGiftPreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperInvitePreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperPageResponse
import core.application.rollingPaper.presentation.response.RollingPaperRecipientsResponse
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Rolling Paper Query", description = "롤링페이퍼 조회 API")
interface RollingPaperQueryApi {
    @Operation(
        summary = "이벤트 기간·상태 조회 (비로그인 허용)",
        description =
            "홈 배너·작성 버튼 노출에 쓴다. status(BEFORE/OPEN/CLOSED)는 요청 시점 서버 시각으로 계산한다. 로그인 없이 호출할 수 있다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
        ],
    )
    fun getEvent(): CustomResponse<RollingPaperEventResponse>

    @Operation(
        summary = "내 롤링페이퍼 요약",
        description =
            "홈 뱃지와 디퍼/비디퍼 홈 분기에 쓴다. 비디퍼도 조회할 수 있다. " +
                "외부인(롤페 웹 로그인) 토큰도 허용되며, 그 경우 `isDeeper=false`, `name` 은 카카오에서 받은 이름이다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
        ],
    )
    fun getMyRollingPaper(principal: RollingPaperPrincipal): CustomResponse<MyRollingPaperResponse>

    @Operation(
        summary = "내가 받은 롤링페이퍼 목록",
        description = "받은 롤페 목록·상세에 쓴다(상세 조회 API 없이 이 목록으로 그린다). 최신순. 내가 받은 글이라 비공개(PRIVATE)도 전부 보인다. 외부인도 허용.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공(받은 글 없으면 빈 목록)", useReturnTypeSchema = true),
        ],
    )
    fun getMyReceived(principal: RollingPaperPrincipal): CustomResponse<MyReceivedRollingPapersResponse>

    @Operation(
        summary = "내가 보낸 롤링페이퍼 목록",
        description = "보낸 롤페 목록. 최신순. 읽음·답장 가능 여부는 내려주지 않는다. 외부인도 허용.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공(보낸 글 없으면 빈 목록)", useReturnTypeSchema = true),
        ],
    )
    fun getMySent(principal: RollingPaperPrincipal): CustomResponse<MySentRollingPapersResponse>

    @Operation(
        summary = "보낼 수 있는 디퍼 목록",
        description =
            "현재 기수 롤페 대상 회원(ACTIVE·현재 기수 소속·현재 기수 역할 보유), 본인·QA 계정 제외. " +
                "정렬: 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순(팀 미배정은 맨 뒤). 검색·팀/파트 다중 필터는 FE. " +
                "teamNumber·part 가 null 이면 미배정. alreadyWritten 은 내가 이미 한 장이라도 쓴 사람(삭제된 글 제외, '작성함' 표시).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
        ],
    )
    fun getRecipients(memberId: MemberId): CustomResponse<RollingPaperRecipientsResponse>

    @Operation(
        summary = "친구 롤링페이퍼 페이지 — 디퍼 목록에서",
        description =
            "디퍼 목록에서 들어가는 친구 페이지. 주인 프로필·받은 롤페 수·목록을 준다(프로필 카드 API 를 따로 부르지 않아도 된다). " +
                "비공개(PRIVATE) 글은 제3자에게 가려진다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공(받은 글 없는 디퍼면 빈 목록)", useReturnTypeSchema = true),
            ApiResponse(responseCode = "403", description = "현재 기수 역할이 없어 권한 없음"),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-04 대상이 현재 기수 디퍼가 아님"),
        ],
    )
    fun getMemberRollingPapers(
        targetMemberId: MemberId,
        memberId: MemberId,
    ): CustomResponse<RollingPaperPageResponse>

    @Operation(
        summary = "친구 롤링페이퍼 페이지 — 초대링크로",
        description = "초대링크로 들어가는 친구 페이지. 응답은 디퍼 페이지와 같다. 로그인했으면 비디퍼·외부인도 볼 수 있다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-03 유효하지 않은 초대링크(형식 오류·없음·주인 탈퇴·삭제)"),
        ],
    )
    fun getRollingPapersByInvite(
        slug: String,
        principal: RollingPaperPrincipal,
    ): CustomResponse<RollingPaperPageResponse>

    @Operation(
        summary = "초대장 첫 화면 (비로그인 허용)",
        description =
            "초대링크를 열면 처음 보는 화면. 로그인 없이 호출 가능하고 개인 식별 정보는 넣지 않는다. " +
                "isMine 은 로그인했고 내 초대장이면 true(비로그인이면 false).",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-03 유효하지 않은 초대링크"),
        ],
    )
    fun getInvitePreview(
        slug: String,
        principal: RollingPaperPrincipal?,
    ): CustomResponse<RollingPaperInvitePreviewResponse>

    @Operation(
        summary = "롤페와 함께 초대장 — 미리보기 (비로그인 허용)",
        description =
            "링크를 열면 처음 보는 화면. 로그인 없이 호출할 수 있고 내용은 주지 않는다(보낸 사람 실명·상태만). " +
                "로그인 토큰이 유효하지 않으면 401. state 로 받는 사람·보낸 사람 화면을 분기한다. " +
                "token 형식 오류·없는 링크·다른 기수·보낸 사람 탈퇴·삭제는 모두 404-06.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "404", description = "ROLLING_PAPER-404-06 유효하지 않은 롤링페이퍼 링크"),
        ],
    )
    fun getGiftPreview(
        @Parameter(description = "링크의 token(소문자+숫자 16자)") token: String,
        principal: RollingPaperPrincipal?,
    ): CustomResponse<RollingPaperGiftPreviewResponse>

    @Operation(
        summary = "내가 보낸 롤링페이퍼 목록 v2",
        description =
            "v1 보낸 목록(rollingPapers)에 더해, 공유 완료했지만 아직 아무도 받지 않은 롤페(pendingRollingPapers)를 함께 준다. 외부인도 허용.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공(보낸 글·대기 중 없으면 빈 목록)", useReturnTypeSchema = true),
        ],
    )
    fun getMySentV2(principal: RollingPaperPrincipal): CustomResponse<MySentRollingPapersV2Response>

    @Operation(
        summary = "내가 받은 롤링페이퍼 목록 v2",
        description =
            "v1 받은 목록에 더해 fromGift(링크로 받은 롤페인지)·hasReplied(내가 이 롤페에 답장한 적 있는지)를 준다. 외부인도 허용.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공(받은 글 없으면 빈 목록)", useReturnTypeSchema = true),
        ],
    )
    fun getMyReceivedV2(principal: RollingPaperPrincipal): CustomResponse<MyReceivedRollingPapersV2Response>
}
