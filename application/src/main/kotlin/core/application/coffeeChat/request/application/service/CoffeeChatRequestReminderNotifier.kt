package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushOptions
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 만료·무응답 안내·콕 찌르기·리마인드 알림을 알림함에 기록한다. 호출한 쪽의 트랜잭션(두 회원 행을 잠근 상태)에서 실행되고,
 * 그 트랜잭션이 롤백되면 알림과 푸시 발송 작업도 함께 사라진다.
 *
 * - 제목·본문은 고정 문구다. 이야기, 오픈채팅 링크, 거절 사유는 어디에도 넣지 않는다. 부가 값은 상대 회원 ID 하나뿐이다.
 * - 수신자 ID 오름차순으로 기록한다.
 * - [push] 를 주면 OS 푸시 발송 작업도 함께 만든다. 같은 중복 방지 키의 첫 기록이 푸시 여부를 정하므로,
 *   한 사건은 언제나 같은 방식(푸시 있음 또는 없음)으로만 기록한다.
 */
@Component
class CoffeeChatRequestReminderNotifier(
    private val inboxNotificationCommandUseCase: InboxNotificationCommandUseCase,
    private val inboxNotificationPushCommandUseCase: InboxNotificationPushCommandUseCase,
) {
    fun notify(
        request: CoffeeChatRequest,
        recipientIds: List<MemberId>,
        message: CoffeeChatReminderMessage,
        occurredAt: Instant,
        push: InboxPushOptions? = null,
    ) {
        val requestId = request.requireId().value
        val target = InboxNotificationTarget(type = CoffeeChatNotificationType.REQUEST_TARGET_TYPE, id = requestId)
        recipientIds
            .sortedBy { it.value }
            .forEach { recipientId ->
                val draft =
                    InboxNotificationDraft.of(
                        type = message.type,
                        category = message.category,
                        target = target,
                        title = message.title,
                        body = message.body,
                        occurredAt = occurredAt,
                        dedupKey = message.dedupKey(requestId, request.currentRoundNo),
                        pushRequested = push != null,
                        payload =
                            mapOf(
                                CoffeeChatNotificationType.COUNTERPART_PAYLOAD_KEY to
                                    request.counterpartOf(recipientId).toString(),
                            ),
                    )
                if (push != null) {
                    inboxNotificationPushCommandUseCase.recordWithPush(recipientId, draft, push)
                } else {
                    inboxNotificationCommandUseCase.record(recipientId, draft)
                }
            }
    }
}

/**
 * 주기 작업과 콕 찌르기가 남기는 알림의 유형·분류·문구·중복 방지 키. 문구는 기획 확정 전의 임시 문구다.
 *
 * 분류: 신청한 회원에게 가는 결과·안내(만료, 무응답 안내)는 "보냄", 응답을 재촉하거나 약속을 알리는 알림은 "리마인드"다.
 * 중복 방지 키: 만료는 신청 한 건에 한 번이라 회차를 넣지 않는다. 나머지는 회차마다 한 번이라 회차 번호를 넣는다.
 */
enum class CoffeeChatReminderMessage(
    val type: CoffeeChatNotificationType,
    val category: InboxNotificationCategory,
    val title: String,
    val body: String,
    private val event: String,
    private val perRound: Boolean = true,
) {
    EXPIRED(
        type = CoffeeChatNotificationType.REQUEST_EXPIRED,
        category = InboxNotificationCategory.SENT,
        title = "커피챗 신청이 만료됐어요",
        body = "응답 기한까지 응답이 없어 신청이 종료됐어요.",
        event = "expired",
        perRound = false,
    ),
    NO_RESPONSE(
        type = CoffeeChatNotificationType.REQUEST_NO_RESPONSE,
        category = InboxNotificationCategory.SENT,
        title = "아직 응답이 오지 않았어요",
        body = "신청 후 48시간이 지나면 콕 찔러 응답을 요청할 수 있어요.",
        event = "no-response",
    ),
    NUDGED(
        type = CoffeeChatNotificationType.REQUEST_NUDGED,
        category = InboxNotificationCategory.REMINDER,
        title = "상대가 응답을 기다리고 있어요",
        body = "커피챗 신청을 확인하고 응답해 주세요.",
        event = "nudged",
    ),
    RESPONSE_REMINDER(
        type = CoffeeChatNotificationType.REQUEST_RESPONSE_REMINDER,
        category = InboxNotificationCategory.REMINDER,
        title = "응답을 기다리는 커피챗 신청이 있어요",
        body = "응답 기한이 지나기 전에 응답해 주세요.",
        event = "response-reminder",
    ),
    MEETING_EVE(
        type = CoffeeChatNotificationType.MEETING_EVE_REMINDER,
        category = InboxNotificationCategory.REMINDER,
        title = "내일 커피챗 약속이 있어요",
        body = "약속 일시와 장소를 확인해 주세요.",
        event = "meeting-eve",
    ),
    MEETING_DAY(
        type = CoffeeChatNotificationType.MEETING_DAY_REMINDER,
        category = InboxNotificationCategory.REMINDER,
        title = "곧 커피챗 약속이 있어요",
        body = "약속 시작 2시간 전이에요.",
        event = "meeting-day",
    ),
    ;

    fun dedupKey(
        requestId: Long,
        roundNo: Int,
    ): String =
        if (perRound) {
            "coffee-chat:request:$requestId:round:$roundNo:$event"
        } else {
            "coffee-chat:request:$requestId:$event"
        }
}
