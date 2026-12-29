package core.domain.coffeeChat.notification

import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationType

/**
 * 커피챗 영역의 알림함 알림 유형. 알림함에는 이름이 그대로 저장되므로 이미 쓴 이름은 바꾸지 않는다.
 * 응답·리마인드·후기 알림은 각 기능을 만들 때 여기에 더한다.
 */
enum class CoffeeChatNotificationType : InboxNotificationType {
    /** 신청을 받은 회원에게: 새 신청이 도착했다. */
    REQUEST_RECEIVED,

    /** 신청한 회원에게: 신청이 접수됐다. */
    REQUEST_SENT,
    ;

    override val area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT
    override val code: String get() = name

    companion object {
        /** 알림이 가리키는 원본 종류. 알림을 눌렀을 때 신청 상세를 찾는 데 쓴다. */
        const val REQUEST_TARGET_TYPE = "COFFEE_CHAT_REQUEST"
    }
}
