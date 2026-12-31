package core.application.notification.application.exception

import core.application.common.exception.BusinessException

class InvalidInboxNotificationQueryException :
    BusinessException(
        NotificationExceptionCode.INVALID_INBOX_NOTIFICATION_QUERY,
    )
