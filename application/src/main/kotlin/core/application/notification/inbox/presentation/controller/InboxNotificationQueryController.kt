package core.application.notification.inbox.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.notification.application.exception.NotificationExceptionCode
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.inbox.presentation.response.InboxNotificationUnreadResponse
import core.application.notification.inbox.presentation.response.InboxNotificationsResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class InboxNotificationQueryController(
    private val inboxNotificationQueryService: InboxNotificationQueryService,
) : InboxNotificationQueryApi {
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/notifications/inbox")
    override fun getNotifications(
        @CurrentMemberId memberId: MemberId,
        @RequestParam area: InboxNotificationArea,
        @RequestParam(required = false, defaultValue = "ALL") filter: InboxNotificationFilter,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false, defaultValue = DEFAULT_PAGE_SIZE) size: Int,
    ): CustomResponse<InboxNotificationsResponse> =
        CustomResponse.ok(
            inboxNotificationQueryService.getNotifications(
                memberId = memberId,
                area = area,
                filter = filter,
                cursor = cursor,
                size = size,
            ),
        )

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/notifications/inbox/unread")
    override fun getUnreadStatus(
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<InboxNotificationUnreadResponse> =
        CustomResponse.ok(inboxNotificationQueryService.getUnreadStatus(memberId))

    // 파라미터 누락·타입 오류도 size 범위, cursor 오류와 같은 코드로 응답해 클라이언트가 한 가지로 처리하게 한다.
    @ExceptionHandler(MethodArgumentTypeMismatchException::class, MissingServletRequestParameterException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleInvalidParameter(): CustomResponse<Void> =
        CustomResponse.error(NotificationExceptionCode.INVALID_INBOX_NOTIFICATION_QUERY)

    companion object {
        private const val DEFAULT_PAGE_SIZE = "20"
    }
}
