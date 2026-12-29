package core.domain.notification.push.port.outbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget

/**
 * 발송 직전에 원본이 아직 이 알림을 보낼 상태인지 영역별로 다시 확인하는 확장 지점.
 * 원본을 가진 도메인이 영역당 하나씩 구현해 빈으로 등록한다. 구현이 없는 영역의 알림은 그대로 보낸다.
 *
 * 기록한 뒤 발송까지 시간이 벌어질 수 있다(예약 발송, 재시도, 장애 복구).
 * 그 사이 약속이 취소됐거나 수신자가 더는 당사자가 아니라면 false 를 돌려 발송을 막는다.
 * 알림함에 남은 알림은 이 결과와 무관하게 그대로 둔다.
 *
 * 발송 작업을 선점한 짧은 트랜잭션 안에서 호출되므로 DB 조회만 하고 외부 호출이나 오래 걸리는 일을 하지 않는다.
 * 그 트랜잭션의 격리 수준은 READ COMMITTED 라서, 조회하면 그 시점에 커밋된 원본 상태가 보인다.
 */
interface InboxPushSendGuard {
    val area: InboxNotificationArea

    /**
     * @param recipientId 푸시를 받을 회원
     * @param type 알림 유형 코드
     * @param target 알림이 가리키는 원본
     */
    fun canSend(
        recipientId: MemberId,
        type: String,
        target: InboxNotificationTarget,
    ): Boolean
}
