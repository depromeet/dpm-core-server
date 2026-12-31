package core.domain.notification.inbox.aggregate

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 회원 한 명의 알림함에 들어 있는 알림 한 건.
 *
 * [readAt] 은 수신자가 이 알림을 읽은 시각일 뿐이다.
 * 커피챗 신청서 열람처럼 원본 도메인이 따로 관리하는 상태와는 연결하지 않는다.
 */
class InboxNotification(
    val id: InboxNotificationId,
    val recipientId: MemberId,
    val area: InboxNotificationArea,
    val type: String,
    val category: InboxNotificationCategory,
    val target: InboxNotificationTarget,
    val title: String,
    val body: String,
    val payload: Map<String, String>,
    val occurredAt: Instant,
    val readAt: Instant?,
    val pushRequested: Boolean,
) {
    val isRead: Boolean get() = readAt != null

    fun cursor(): InboxNotificationCursor = InboxNotificationCursor(occurredAt = occurredAt, id = id)

    companion object {
        /** 알림함 보관 기간. 목록, 미읽음 여부, 읽음 처리가 같은 기준을 쓴다. */
        val RETENTION: Duration = Duration.ofDays(30)

        /**
         * 이 시각 이후(같은 시각 포함)에 발생한 알림만 보인다.
         *
         * 발생 시각을 마이크로초로 저장하므로 기준 시각도 여기서 마이크로초로 자른다.
         * 자르지 않으면 드라이버가 남은 나노초를 반올림해 호출 경로마다 경계 판단이 달라진다.
         */
        fun visibleFrom(now: Instant): Instant = now.truncatedTo(ChronoUnit.MICROS).minus(RETENTION)
    }
}
