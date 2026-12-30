package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.application.service.MyMeetupPeriod
import core.application.community.meetup.application.service.MyMeetupRole
import core.application.community.meetup.presentation.response.MeetupDetailResponse
import core.application.community.meetup.presentation.response.MeetupShareResponse
import core.application.community.meetup.presentation.response.MeetupsResponse
import core.application.community.meetup.presentation.response.MyMeetupsResponse
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Community Meetup Query", description = "모임 목록·상세·내 모임·공유 API")
interface MeetupQueryApi {
    @Operation(summary = "모임 목록", description = "카테고리 필터 optional. 종료·취소 모임 제외. 정렬 meetAt ASC.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "목록 성공 (빈 목록도 200)", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 category enum 값 오류",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "GLOBAL-403-01 권한 없음 (read:meetup)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun list(
        category: String?,
        memberId: MemberId,
    ): CustomResponse<MeetupsResponse>

    @Operation(summary = "모임 상세", description = "역할·상태·오픈채팅 연결 여부에 따라 응답 필드가 분기.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "상세 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "403",
                description = "GLOBAL-403-01 권한 없음 (read:meetup)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getDetail(
        meetupId: MeetupId,
        memberId: MemberId,
    ): CustomResponse<MeetupDetailResponse>

    @Operation(
        summary = "내 모임",
        description = "period(UPCOMING|PAST) × role(ALL|HOSTED|JOINED). 비어도 200.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "내 모임 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "GLOBAL-400-01 period/role enum 값 오류",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun listMy(
        period: MyMeetupPeriod,
        role: MyMeetupRole,
        memberId: MemberId,
    ): CustomResponse<MyMeetupsResponse>

    @Operation(summary = "모임 공유 데이터", description = "QR 은 클라이언트가 shareUrl 로 자체 생성.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "공유 데이터 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getShare(meetupId: MeetupId): CustomResponse<MeetupShareResponse>
}
