package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.presentation.request.MeetupCreateRequest
import core.application.community.meetup.presentation.request.MeetupOpenChatUpdateRequest
import core.application.community.meetup.presentation.request.MeetupUpdateRequest
import core.application.community.meetup.presentation.response.MeetupCreatedResponse
import core.application.community.meetup.presentation.response.MeetupDetailResponse
import core.application.community.meetup.presentation.response.MeetupOpenChatResponse
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

/**
 * 모임 명령(Command) API — 개설·수정·오픈채팅·전체 취소.
 */
@Tag(name = "Community Meetup Command", description = "모임 개설·수정·오픈채팅·전체 취소 API")
interface MeetupCommandApi {
    @Operation(summary = "모임 개설", description = "최종 제출. 개설자 participant 자동 생성. 상태 OPEN.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "개설 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "MEETUP-400-01 모임명·소개 / 400-02 과거 일시 / 400-03 장소 / 400-06 이미지 소유자 아님 / 400-07 카테고리",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "GLOBAL-403-01 개설 권한 없음 (create:meetup)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun create(
        memberId: MemberId,
        request: MeetupCreateRequest,
    ): CustomResponse<MeetupCreatedResponse>

    @Operation(summary = "모임 수정", description = "개설자만 가능. 일정/장소 변경 시 참여자에게 알림 발송.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "수정 후 상세", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "MEETUP-400-04 capacity 축소 불가 / 기타 유효성",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "MEETUP-403-03 개설자 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "MEETUP-409-05 CLOSED/CANCELED 상태 수정 불가",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun update(
        meetupId: MeetupId,
        memberId: MemberId,
        request: MeetupUpdateRequest,
    ): CustomResponse<MeetupDetailResponse>

    @Operation(
        summary = "모임 전체 취소",
        description = "개설자만 가능. 상태 CANCELED, 참여자 전원에게 알림 발송.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "취소 성공 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "MEETUP-403-03 개설자 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "MEETUP-409-06 이미 종료·취소",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun cancel(
        meetupId: MeetupId,
        memberId: MemberId,
    ): CustomResponse<Void>

    @Operation(
        summary = "오픈채팅 링크 등록·수정",
        description = "개설자만 가능. 최초 등록 시 참여자에게 알림. 재등록은 알림 미발송.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "등록·수정 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "MEETUP-400-05 링크 형식 오류",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "MEETUP-403-03 개설자 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun updateOpenChat(
        meetupId: MeetupId,
        memberId: MemberId,
        request: MeetupOpenChatUpdateRequest,
    ): CustomResponse<MeetupOpenChatResponse>
}
