package core.application.community.meetup.application.notification

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.notification.GatheringNotificationType
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import org.springframework.stereotype.Component

/**
 * 모임 영역의 알림이 가리키는 원본의 현재 상태를 돌려준다.
 * 삭제되지 않은 모임만 반환하며, 한 페이지에 나온 원본을 한 번에 조회한다.
 */
@Component
class GatheringInboxActionResolver(
    private val meetupPort: MeetupPersistencePort,
) : InboxNotificationActionResolver {
    override val area: InboxNotificationArea = InboxNotificationArea.GATHERING

    override fun resolve(
        recipientId: MemberId,
        targets: Set<InboxNotificationTarget>,
    ): Map<InboxNotificationTarget, InboxNotificationTargetState> {
        val meetupTargets = targets.filter { it.type == GatheringNotificationType.TARGET_TYPE }
        if (meetupTargets.isEmpty()) return emptyMap()

        val meetupIds = meetupTargets.map { MeetupId(it.id) }
        val meetups = meetupPort.findAllById(meetupIds).associateBy { it.id!! }

        return meetupTargets.mapNotNull { target ->
            val meetup = meetups[MeetupId(target.id)] ?: return@mapNotNull null
            target to
                InboxNotificationTargetState(
                    status = meetup.status.name,
                    availableActions = availableActionsFor(meetup),
                )
        }.toMap()
    }

    private fun availableActionsFor(meetup: Meetup): List<String> =
        when (meetup.status) {
            MeetupStatus.OPEN, MeetupStatus.FULL, MeetupStatus.CLOSED -> listOf(ACTION_VIEW)
            MeetupStatus.CANCELED -> emptyList()
        }

    companion object {
        private const val ACTION_VIEW = "VIEW"
    }
}
