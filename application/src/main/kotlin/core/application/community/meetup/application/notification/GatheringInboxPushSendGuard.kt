package core.application.community.meetup.application.notification

import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.notification.GatheringNotificationType
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.port.outbound.InboxPushSendGuard
import org.springframework.stereotype.Component

/**
 * 모임 알림 발송 직전 재검사.
 * - [GatheringNotificationType.GATHERING_CANCELED] 는 모임이 CANCELED 여야 의미가 있다.
 * - 나머지는 모임이 CANCELED 로 바뀌었으면 발송하지 않는다.
 * - 개설자 대상 알림은 수신자가 아직 개설자인지 확인한다.
 * - 참여자 대상 알림은 수신자가 아직 활성 참여자인지 확인한다.
 */
@Component
class GatheringInboxPushSendGuard(
    private val meetupPort: MeetupPersistencePort,
    private val participantPort: MeetupParticipantPersistencePort,
) : InboxPushSendGuard {
    override val area: InboxNotificationArea = InboxNotificationArea.GATHERING

    override fun canSend(
        recipientId: MemberId,
        type: String,
        target: InboxNotificationTarget,
    ): Boolean {
        if (target.type != GatheringNotificationType.TARGET_TYPE) return false
        val meetupId = MeetupId(target.id)
        val meetup = meetupPort.findById(meetupId) ?: return false

        return when (type) {
            GatheringNotificationType.GATHERING_CANCELED.name ->
                meetup.status == MeetupStatus.CANCELED
            GatheringNotificationType.GATHERING_FIRST_JOIN_NO_CHAT.name,
            GatheringNotificationType.GATHERING_FIRST_JOIN_WITH_CHAT.name,
            GatheringNotificationType.GATHERING_PARTICIPANT_CANCELED.name,
            ->
                meetup.status != MeetupStatus.CANCELED && recipientId == meetup.hostMemberId
            GatheringNotificationType.GATHERING_OPEN_CHAT_REGISTERED.name,
            GatheringNotificationType.GATHERING_SCHEDULE_CHANGED.name,
            ->
                meetup.status != MeetupStatus.CANCELED &&
                    participantPort.findActiveByMeetupIdAndMemberId(meetupId, recipientId) != null
            else -> false
        }
    }
}
