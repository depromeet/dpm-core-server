package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InboxNotificationNotFoundException
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.domain.notification.inbox.vo.InboxNotificationId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

@Service
class InboxNotificationReadService(
    private val inboxNotificationPersistencePort: InboxNotificationPersistencePort,
    private val clock: Clock,
) {
    /**
     * 본인 알림 한 건을 읽음으로 바꾼다. 이미 읽은 알림이면 처음 읽은 시각을 그대로 둔다.
     * 없는 알림, 다른 회원의 알림, 보관 기간이 지난 알림은 구분하지 않고 같은 404 로 응답한다.
     *
     * 읽을 수 있는 알림인지를 잠금 없는 조회로 먼저 확인한다. 바로 UPDATE 하면 다른 회원의 알림이라도
     * 그 행의 잠금을 기다린 뒤에야 조건에서 탈락해, 없는 알림과 응답 시간이 달라진다.
     *
     * 알림을 읽었다는 사실만 남긴다. 신청서 열람 같은 원본 도메인의 상태는 바꾸지 않는다.
     */
    @Transactional
    fun markAsRead(
        memberId: MemberId,
        notificationId: InboxNotificationId,
    ) {
        // 읽은 시각은 저장 정밀도(마이크로초)에 맞춘다. 보관 기준은 목록·미읽음과 같은 계산을 쓴다.
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val visibleFrom = InboxNotification.visibleFrom(now)
        if (!inboxNotificationPersistencePort.existsVisible(notificationId, memberId, visibleFrom)) {
            throw InboxNotificationNotFoundException()
        }
        // 이미 읽은 알림이면 아무 행도 바뀌지 않는다. 처음 읽은 시각을 유지한 채 성공으로 끝낸다.
        inboxNotificationPersistencePort.markAsRead(notificationId, memberId, visibleFrom, now)
    }
}
