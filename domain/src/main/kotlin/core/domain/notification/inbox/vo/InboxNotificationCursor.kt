package core.domain.notification.inbox.vo

import java.time.Instant

/** 목록의 마지막 항목 위치. 다음 페이지는 (발생 시각, ID) 가 이 값보다 앞선 항목부터 시작한다. */
data class InboxNotificationCursor(
    val occurredAt: Instant,
    val id: InboxNotificationId,
)
