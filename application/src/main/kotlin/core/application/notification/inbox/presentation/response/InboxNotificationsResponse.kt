package core.application.notification.inbox.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "알림함 목록 한 페이지. 발생 시각 최신순이며 같은 시각이면 ID 가 큰 알림이 먼저 온다")
data class InboxNotificationsResponse(
    @field:Schema(description = "알림 목록")
    val notifications: List<InboxNotificationResponse>,
    @field:Schema(description = "다음 페이지가 있는지 여부", example = "true")
    val hasNext: Boolean,
    @field:Schema(
        description = "다음 페이지를 요청할 때 cursor 로 그대로 보내는 값. 다음 페이지가 없으면 null",
        example = "MTc5ODUwMjQwMDAwMDAwMDoxNTI",
        nullable = true,
    )
    val nextCursor: String?,
)
