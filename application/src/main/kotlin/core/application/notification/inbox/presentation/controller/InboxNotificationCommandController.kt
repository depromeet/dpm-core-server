package core.application.notification.inbox.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.common.exception.GlobalExceptionCode
import core.application.notification.inbox.application.service.InboxNotificationReadService
import core.application.security.annotation.CurrentMemberId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.vo.InboxNotificationId
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestController
class InboxNotificationCommandController(
    private val inboxNotificationReadService: InboxNotificationReadService,
) : InboxNotificationCommandApi {
    @PreAuthorize("isAuthenticated()")
    @PatchMapping("/v1/notifications/inbox/{notificationId}/read")
    override fun markAsRead(
        @CurrentMemberId memberId: MemberId,
        @PathVariable notificationId: Long,
    ): CustomResponse<Void> {
        inboxNotificationReadService.markAsRead(memberId, InboxNotificationId(notificationId))
        return CustomResponse.noContent()
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleInvalidParameter(): CustomResponse<Void> = CustomResponse.error(GlobalExceptionCode.INVALID_INPUT)
}
