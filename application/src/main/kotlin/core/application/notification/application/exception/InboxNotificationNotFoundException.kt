package core.application.notification.application.exception

import core.application.common.exception.BusinessException

class InboxNotificationNotFoundException :
    BusinessException(
        NotificationExceptionCode.INBOX_NOTIFICATION_NOT_FOUND,
    )
