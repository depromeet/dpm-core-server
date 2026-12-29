package core.application.notification.inbox.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.inbox.presentation.response.InboxNotificationUnreadResponse
import core.application.notification.inbox.presentation.response.InboxNotificationsResponse
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Notification Inbox Query", description = "커피챗·모임 통합 알림함 조회 API")
interface InboxNotificationQueryApi {
    @Operation(
        summary = "본인 알림함 목록 조회",
        description =
            "로그인한 회원의 알림을 탭(area)별로 조회한다. 발생 시각 최신순이며 같은 시각이면 ID 가 큰 알림이 먼저 온다. " +
                "발생한 지 30일이 지난 알림은 내려가지 않는다. 푸시 수신 설정과 관계없이 조회된다. " +
                "다음 페이지는 응답의 nextCursor 를 cursor 로 그대로 보내 요청한다. " +
                "availableActions 와 targetStatus 는 조회 시점의 원본 상태를 반영한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "조회 조건 오류 (NOTIFICATION-400-02): area 누락, 정의되지 않은 area·filter, " +
                        "숫자가 아니거나 범위(1~50) 밖인 size, 해석할 수 없는 cursor",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "롤링페이퍼 외부인 토큰으로 호출 (JWT-403-1). 회원 토큰으로만 호출할 수 있다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getNotifications(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "조회할 탭", required = true) area: InboxNotificationArea,
        @Parameter(description = "필터. 생략하면 ALL") filter: InboxNotificationFilter,
        @Parameter(description = "이전 응답의 nextCursor. 첫 페이지는 생략한다") cursor: String?,
        @Parameter(description = "한 페이지 크기. 1~50, 생략하면 20") size: Int,
    ): CustomResponse<InboxNotificationsResponse>

    @Operation(
        summary = "본인 알림함 미읽음 여부 조회",
        description =
            "읽지 않은 알림이 있는지 전체와 탭별로 알려준다. " +
                "목록과 같은 기준으로 발생한 지 30일이 지난 알림은 세지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description = "인증 필요",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "롤링페이퍼 외부인 토큰으로 호출 (JWT-403-1). 회원 토큰으로만 호출할 수 있다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getUnreadStatus(
        @Parameter(hidden = true) memberId: MemberId,
    ): CustomResponse<InboxNotificationUnreadResponse>
}
