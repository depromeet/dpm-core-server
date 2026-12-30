package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.presentation.response.MeetupJoinedResponse
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Community Meetup Participant", description = "모임 참여·취소 API")
interface MeetupParticipantApi {
    @Operation(summary = "모임 참여", description = "승인 없이 즉시 확정. 정원·상태 체크 후 409 가능.")
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "참여 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "403",
                description = "GLOBAL-403-01 권한 없음 (create:meetup-participant)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-02 모임 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "MEETUP-409-01 이미 참여 / 409-02 정원 마감 / 409-03 종료·취소",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun join(
        meetupId: MeetupId,
        memberId: MemberId,
    ): CustomResponse<MeetupJoinedResponse>

    @Operation(summary = "내 참여 취소", description = "개설자는 사용 불가(409). 재참여 허용.")
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "취소 성공 (data 없음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEETUP-404-03 참여 이력 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description = "MEETUP-409-04 개설자는 전체 취소 사용",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun leave(
        meetupId: MeetupId,
        memberId: MemberId,
    ): CustomResponse<Void>
}
