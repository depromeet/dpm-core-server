package core.application.notification.inbox.presentation.response

import core.domain.notification.inbox.enums.InboxNotificationArea
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "읽지 않은 알림 여부")
data class InboxNotificationUnreadResponse(
    @field:Schema(description = "어느 탭이든 읽지 않은 알림이 하나라도 있는지 여부", example = "true")
    val hasUnread: Boolean,
    @field:Schema(description = "탭별 읽지 않은 알림 여부. 모든 탭이 항상 들어 있다")
    val areas: List<InboxNotificationAreaUnreadResponse>,
) {
    companion object {
        fun of(unreadAreas: Set<InboxNotificationArea>): InboxNotificationUnreadResponse =
            InboxNotificationUnreadResponse(
                hasUnread = unreadAreas.isNotEmpty(),
                areas =
                    InboxNotificationArea.entries.map { area ->
                        InboxNotificationAreaUnreadResponse(area = area, hasUnread = area in unreadAreas)
                    },
            )
    }
}

@Schema(description = "탭 하나의 읽지 않은 알림 여부")
data class InboxNotificationAreaUnreadResponse(
    @field:Schema(description = "탭", example = "COFFEE_CHAT")
    val area: InboxNotificationArea,
    @field:Schema(description = "이 탭에 읽지 않은 알림이 있는지 여부", example = "true")
    val hasUnread: Boolean,
)
