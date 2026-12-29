package core.application.community.meetup.application.notification

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.event.MeetupNotificationEvent
import core.domain.member.vo.MemberId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.format.DateTimeFormatter

/**
 * 모임 알림 발송 지점. 호출자는 트랜잭션 내부에서 이 클래스를 통해 이벤트를 발행하고,
 * 트랜잭션 커밋 후 리스너가 실제 Expo 푸시를 수행한다.
 *
 * 수신자 결정은 **호출부(서비스)** 에서 미리 해 둔 뒤 payload 로 넘긴다 — 리스너는 추가 쿼리를 하지 않는다.
 */
@Component
class MeetupNotificationDispatcher(
    private val eventPublisher: ApplicationEventPublisher,
) {
    /** 첫 참여. 개설자 1인에게 발송. [openChatRegistered] 로 템플릿 분기. */
    fun notifyFirstJoin(
        meetup: Meetup,
        openChatRegistered: Boolean,
    ) {
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.FirstJoin(
                meetupId = meetupId.value,
                title = meetup.title,
                hostMemberId = meetup.hostMemberId.value,
                hasOpenChat = openChatRegistered,
            ),
        )
    }

    /** 오픈채팅 최초 등록. 기존 참여자 전원(개설자 제외)에게 발송. */
    fun notifyOpenChatRegistered(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.OpenChatRegistered(
                meetupId = meetupId.value,
                title = meetup.title,
                recipientMemberIds = recipientMemberIds.map { it.value },
            ),
        )
    }

    /** 일정 또는 장소 변경. 현재 참여자(개설자 제외). */
    fun notifyScheduleOrPlaceChanged(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.ScheduleChanged(
                meetupId = meetupId.value,
                meetAt = meetup.meetAt.format(MEET_AT_FORMATTER),
                placeName = meetup.place.name,
                recipientMemberIds = recipientMemberIds.map { it.value },
            ),
        )
    }

    /** 전체 취소. 취소 직전 참여자 전원(개설자 제외). */
    fun notifyMeetupCanceled(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.Canceled(
                meetupId = meetupId.value,
                title = meetup.title,
                recipientMemberIds = recipientMemberIds.map { it.value },
            ),
        )
    }

    /** 시작 1시간 전 리마인드. 스케줄러에서 호출. */
    fun notifyUpcomingReminder(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.UpcomingReminder(
                meetupId = meetupId.value,
                title = meetup.title,
                recipientMemberIds = recipientMemberIds.map { it.value },
            ),
        )
    }

    /** 참여자 취소. 개설자에게 "N/CAP 명 남음" 안내. */
    fun notifyParticipantCanceled(
        meetup: Meetup,
        cancelerName: String,
        currentCount: Int,
    ) {
        val meetupId = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }
        eventPublisher.publishEvent(
            MeetupNotificationEvent.ParticipantCanceled(
                meetupId = meetupId.value,
                hostMemberId = meetup.hostMemberId.value,
                name = cancelerName,
                currentCount = currentCount,
                capacity = meetup.capacity,
            ),
        )
    }

    companion object {
        /** 모임 알림 본문에 표시되는 일시 포맷(예: "1월 10일 19:00"). */
        private val MEET_AT_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
    }
}
