package core.domain.coffeeChat.notification

import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationType

/**
 * 커피챗 영역의 알림함 알림 유형. 알림함에는 이름이 그대로 저장되므로 이미 쓴 이름은 바꾸지 않는다.
 * 후기 알림은 그 기능을 만들 때 여기에 더한다.
 *
 * 모든 유형의 부가 값(payload)은 [COUNTERPART_PAYLOAD_KEY] 하나만 쓴다.
 * 이야기, 오픈채팅 링크, 거절 사유는 제목·본문·부가 값 어디에도 넣지 않는다.
 */
enum class CoffeeChatNotificationType : InboxNotificationType {
    /** 신청을 받은 회원에게: 새 신청이 도착했다. */
    REQUEST_RECEIVED,

    /** 신청한 회원에게: 신청이 접수됐다. */
    REQUEST_SENT,

    /** 신청한 회원에게: 받은 회원이 신청을 처음 열어 봤다. 신청 한 건에 한 번만 생긴다. */
    REQUEST_VIEWED,

    /** 두 당사자에게: 일정이 확정됐다. */
    REQUEST_CONFIRMED,

    /** 일정을 제안한 회원에게: 상대가 거절했다. 사유는 담지 않는다. */
    REQUEST_REJECTED,

    /** 신청을 받은 회원에게: 신청자가 신청을 거뒀다. */
    REQUEST_WITHDRAWN,

    /** 신청한 회원에게: 응답 기한까지 응답이 없어 신청이 만료됐다. */
    REQUEST_EXPIRED,

    /** 신청한 회원에게: 신청 후 24시간 동안 응답이 없다. 회차마다 한 번만 생긴다. */
    REQUEST_NO_RESPONSE,

    /** 응답할 회원에게: 신청한 회원이 직접 콕 찔렀다. 회차마다 한 번만 생긴다. */
    REQUEST_NUDGED,

    /** 응답할 회원에게: 신청 후 48시간 동안 응답하지 않았다(자동). 회차마다 한 번만 생긴다. */
    REQUEST_RESPONSE_REMINDER,

    /** 두 당사자에게: 확정된 약속 전날 20시(KST)의 리마인드. */
    MEETING_EVE_REMINDER,

    /** 두 당사자에게: 확정된 약속 2시간 전의 리마인드. */
    MEETING_DAY_REMINDER,
    ;

    override val area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT
    override val code: String get() = name

    companion object {
        /** 알림이 가리키는 원본 종류. 알림을 눌렀을 때 신청 상세를 찾는 데 쓴다. */
        const val REQUEST_TARGET_TYPE = "COFFEE_CHAT_REQUEST"

        /** 알림에서 상대 회원을 가리키는 부가 값의 이름. 값은 회원 ID 다. */
        const val COUNTERPART_PAYLOAD_KEY = "counterpartMemberId"
    }
}
