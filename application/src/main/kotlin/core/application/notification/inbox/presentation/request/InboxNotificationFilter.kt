package core.application.notification.inbox.presentation.request

import core.domain.notification.inbox.enums.InboxNotificationCategory

/** 알림함 목록 필터. ALL 은 분류를 가리지 않는다. */
enum class InboxNotificationFilter(
    val category: InboxNotificationCategory?,
) {
    ALL(null),
    RECEIVED(InboxNotificationCategory.RECEIVED),
    SENT(InboxNotificationCategory.SENT),
    REMINDER(InboxNotificationCategory.REMINDER),
}
