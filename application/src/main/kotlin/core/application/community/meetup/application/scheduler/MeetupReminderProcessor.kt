package core.application.community.meetup.application.scheduler

import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 모임 1건의 리마인더 처리 단위.
 *
 * - `MeetupReminderScheduler` 에서 후보 id 를 받아 건별로 호출된다.
 * - 각 호출을 `REQUIRES_NEW` 로 격리해 한 건이 실패해도 다른 모임의 처리에 영향 없음.
 * - 조건부 UPDATE(`tryMarkReminderSent`) 로 다중 노드에서도 1회만 알림이 발행되도록 보장한다.
 * - 별도 Component 로 분리한 이유: 같은 bean 내부 호출은 Spring 프록시를 우회해 트랜잭션 전파가 적용되지 않기 때문.
 */
@Component
class MeetupReminderProcessor(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val participantPersistencePort: MeetupParticipantPersistencePort,
    private val notificationDispatcher: MeetupNotificationDispatcher,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun processReminder(
        meetupId: MeetupId,
        now: LocalDateTime,
    ) {
        // 조건부 UPDATE — 다른 노드가 먼저 처리했다면 false 반환, 스킵한다.
        if (!meetupPersistencePort.tryMarkReminderSent(meetupId, now)) return

        val meetup = meetupPersistencePort.findById(meetupId) ?: return
        val recipients = participantPersistencePort.findActiveByMeetupId(meetupId).map { it.memberId }
        if (recipients.isEmpty()) return

        notificationDispatcher.notifyUpcomingReminder(meetup, recipients)
        logger.info("meetup reminder dispatched: meetupId={}, recipients={}", meetupId.value, recipients.size)
    }
}
