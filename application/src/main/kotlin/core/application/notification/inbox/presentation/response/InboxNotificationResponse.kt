package core.application.notification.inbox.presentation.response

import com.fasterxml.jackson.annotation.JsonProperty
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "알림함의 알림 한 건")
data class InboxNotificationResponse(
    @field:Schema(description = "알림 ID", example = "152")
    val notificationId: Long,
    @field:Schema(description = "알림이 속한 탭", example = "COFFEE_CHAT")
    val area: InboxNotificationArea,
    @field:Schema(
        description = "알림 유형. 영역마다 값이 따로 정해지며 같은 영역 안에서 유일하다",
        example = "REQUEST_RECEIVED",
    )
    val type: String,
    @field:Schema(description = "필터 분류", example = "RECEIVED")
    val category: InboxNotificationCategory,
    @field:Schema(description = "알림이 가리키는 원본의 종류", example = "COFFEE_CHAT_REQUEST")
    val targetType: String,
    @field:Schema(description = "알림이 가리키는 원본의 ID", example = "31")
    val targetId: Long,
    @field:Schema(description = "알림이 만들어질 때의 제목", example = "커피챗 신청이 도착했어요")
    val title: String,
    @field:Schema(description = "알림이 만들어질 때의 본문", example = "신청 내용을 확인해 주세요")
    val body: String,
    @field:Schema(
        description = "유형별 부가 값. 화면 이동과 표시에 필요한 짧은 문자열만 들어 있고 없으면 빈 객체다",
        example = """{"round":"1"}""",
    )
    val payload: Map<String, String>,
    @field:Schema(description = "알림이 발생한 시각. UTC(Instant, ISO-8601 Z)")
    val occurredAt: Instant,
    // is 로 시작하는 Boolean 은 OpenAPI 스키마에서 read 로 바뀌어 실제 응답과 어긋나므로 이름을 고정한다.
    @get:JsonProperty("isRead")
    @field:Schema(description = "알림을 읽었는지 여부. 원본(예: 신청서)을 열람했는지와는 별개다", example = "false")
    val isRead: Boolean,
    @field:Schema(description = "알림을 처음 읽은 시각. 읽지 않았으면 null. UTC(Instant, ISO-8601 Z)", nullable = true)
    val readAt: Instant?,
    @field:ArraySchema(
        arraySchema =
            Schema(
                description =
                    "원본의 현재 상태에서 지금 할 수 있는 행동. 값은 영역마다 정해진다. " +
                        "할 수 있는 행동이 없거나 해당 영역이 아직 행동 조회를 지원하지 않으면 빈 배열이다",
            ),
        schema = Schema(type = "string", example = "ACCEPT"),
    )
    val availableActions: List<String>,
    @field:Schema(
        description = "원본의 현재 상태. 값은 영역마다 정해지며 보여줄 상태가 없으면 null",
        example = "ACCEPTED",
        nullable = true,
    )
    val targetStatus: String?,
) {
    companion object {
        fun of(
            notification: InboxNotification,
            targetState: InboxNotificationTargetState,
        ): InboxNotificationResponse =
            InboxNotificationResponse(
                notificationId = notification.id.value,
                area = notification.area,
                type = notification.type,
                category = notification.category,
                targetType = notification.target.type,
                targetId = notification.target.id,
                title = notification.title,
                body = notification.body,
                payload = notification.payload,
                occurredAt = notification.occurredAt,
                isRead = notification.isRead,
                readAt = notification.readAt,
                availableActions = targetState.availableActions,
                targetStatus = targetState.status,
            )
    }
}
