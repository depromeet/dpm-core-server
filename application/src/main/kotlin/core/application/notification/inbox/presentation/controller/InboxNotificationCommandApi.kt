package core.application.notification.inbox.presentation.controller

import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Notification Inbox Command", description = "커피챗·모임 통합 알림함 읽음 처리 API")
interface InboxNotificationCommandApi {
    @Operation(
        summary = "본인 알림 읽음 처리",
        description =
            "알림 한 건을 읽음으로 바꾼다. 이미 읽은 알림에 다시 요청해도 성공하며 처음 읽은 시각은 바뀌지 않는다. " +
                "알림을 읽었다는 표시만 남기며 신청서 열람 같은 원본의 상태는 바꾸지 않는다. " +
                "없는 알림, 다른 회원의 알림, 발생한 지 30일이 지난 알림은 모두 404 로 응답한다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "204",
                description = "읽음 처리 성공(멱등). HTTP 204 이며 응답 본문은 없다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "400",
                description = "notificationId 가 숫자가 아님 (GLOBAL-400-01)",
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
            ApiResponse(
                responseCode = "404",
                description = "알림 없음 (NOTIFICATION-404-02)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun markAsRead(
        @Parameter(hidden = true) memberId: MemberId,
        @Parameter(description = "읽음 처리할 알림 ID", required = true) notificationId: Long,
    ): CustomResponse<Void>
}
