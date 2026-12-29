package core.application.community.meetup.application.event

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.community.meetup.event.MeetupNotificationEvent
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 모임 알림 리스너. 각 [MeetupNotificationEvent] 타입을 받아 템플릿·수신자·data 맵을 구성하고
 * [AbsenceReasonPushService] 를 통해 Expo 푸시로 전송한다.
 *
 * - `@TransactionalEventListener(AFTER_COMMIT)` 로 트랜잭션 성공 후에만 발송된다.
 * - `@Async` 로 비동기 실행 — 발송 지연이 호출 트랜잭션에 영향을 주지 않는다.
 * - data 맵에는 항상 `type` 키(enum .name) 와 `meetupId` 가 들어가 클라이언트 딥링크 분기에 쓰인다.
 */
@Component
class MeetupNotificationListener(
    private val pushes: AbsenceReasonPushService,
) {
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onFirstJoin(event: MeetupNotificationEvent.FirstJoin) {
        val type =
            if (event.hasOpenChat) {
                NotificationMessageType.MEETUP_FIRST_JOIN_WITH_CHAT
            } else {
                NotificationMessageType.MEETUP_FIRST_JOIN_NO_CHAT
            }
        pushes.send(
            recipients = listOf(MemberId(event.hostMemberId)),
            type = type,
            variables = mapOf("title" to event.title),
            data = mapOf("meetupId" to event.meetupId),
        )
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onOpenChatRegistered(event: MeetupNotificationEvent.OpenChatRegistered) {
        if (event.recipientMemberIds.isEmpty()) return
        pushes.send(
            recipients = event.recipientMemberIds.map { MemberId(it) },
            type = NotificationMessageType.MEETUP_OPEN_CHAT_REGISTERED,
            variables = mapOf("title" to event.title),
            data = mapOf("meetupId" to event.meetupId),
        )
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onScheduleChanged(event: MeetupNotificationEvent.ScheduleChanged) {
        if (event.recipientMemberIds.isEmpty()) return
        pushes.send(
            recipients = event.recipientMemberIds.map { MemberId(it) },
            type = NotificationMessageType.MEETUP_SCHEDULE_CHANGED,
            variables = mapOf("meetAt" to event.meetAt, "placeName" to event.placeName),
            data = mapOf("meetupId" to event.meetupId),
        )
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onCanceled(event: MeetupNotificationEvent.Canceled) {
        if (event.recipientMemberIds.isEmpty()) return
        pushes.send(
            recipients = event.recipientMemberIds.map { MemberId(it) },
            type = NotificationMessageType.MEETUP_CANCELED,
            variables = mapOf("title" to event.title),
            data = mapOf("meetupId" to event.meetupId),
        )
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onUpcomingReminder(event: MeetupNotificationEvent.UpcomingReminder) {
        if (event.recipientMemberIds.isEmpty()) return
        pushes.send(
            recipients = event.recipientMemberIds.map { MemberId(it) },
            type = NotificationMessageType.MEETUP_UPCOMING_REMINDER,
            variables = mapOf("title" to event.title),
            data = mapOf("meetupId" to event.meetupId),
        )
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onParticipantCanceled(event: MeetupNotificationEvent.ParticipantCanceled) {
        pushes.send(
            recipients = listOf(MemberId(event.hostMemberId)),
            type = NotificationMessageType.MEETUP_PARTICIPANT_CANCELED,
            variables =
                mapOf(
                    "name" to event.name,
                    "currentCount" to event.currentCount,
                    "capacity" to event.capacity,
                ),
            data = mapOf("meetupId" to event.meetupId),
        )
    }
}
