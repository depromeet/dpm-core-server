package core.domain.notification.inbox.vo

import core.domain.notification.inbox.enums.InboxNotificationArea

/**
 * 알림 유형. 영역마다 자기 도메인 안에 enum 으로 선언해 구현한다.
 * 공통 알림함은 [code] 문자열만 저장하므로 유형이 늘어도 공통 코드를 고치지 않는다.
 *
 * ```
 * enum class CoffeeChatNotificationType : InboxNotificationType {
 *     REQUEST_RECEIVED,
 *     ;
 *
 *     override val area = InboxNotificationArea.COFFEE_CHAT
 *     override val code: String get() = name
 * }
 * ```
 */
interface InboxNotificationType {
    val area: InboxNotificationArea

    /** 영역 안에서 유일한 유형 이름. 대문자·숫자·밑줄만 쓰며 50자를 넘지 않는다. */
    val code: String
}
