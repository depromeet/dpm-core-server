package core.domain.notification.inbox.enums

/**
 * 알림함 필터 분류. 수신자 입장에서 정해지며 기록을 요청하는 도메인이 지정한다.
 * 같은 사건이라도 수신자에 따라 분류가 다를 수 있다(신청한 쪽은 SENT, 받은 쪽은 RECEIVED).
 */
enum class InboxNotificationCategory {
    RECEIVED,
    SENT,
    REMINDER,
}
