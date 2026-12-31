package core.domain.notification.push.aggregate

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.vo.InboxPushDeliveryId
import java.time.Instant

/**
 * 실행자 하나가 선점한 발송 작업. 보낼 내용은 선점한 시점의 알림 행에서 읽은 값이다.
 *
 * @property attemptCount 이번 선점까지 포함한 시도 횟수
 * @property claimToken 이번 선점을 가리키는 값. 결과를 기록할 때 이 값이 그대로일 때만 쓴다.
 *   선점이 만료돼 다른 실행자가 이어받았다면 값이 바뀌어 늦게 도착한 결과는 버려진다.
 */
class InboxPushDelivery(
    val id: InboxPushDeliveryId,
    val inboxNotificationId: InboxNotificationId,
    val recipientId: MemberId,
    val area: InboxNotificationArea,
    val type: String,
    val target: InboxNotificationTarget,
    val title: String,
    val body: String,
    val validUntil: Instant,
    val attemptCount: Int,
    val claimToken: String,
)
