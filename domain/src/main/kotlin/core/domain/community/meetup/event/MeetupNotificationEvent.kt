package core.domain.community.meetup.event

/**
 * 모임 알림 이벤트. application 서비스가 트랜잭션 내부에서 발행하고,
 * 트랜잭션 커밋 이후 [core.application.community.meetup.application.event.MeetupNotificationListener]
 * 가 받아 실제 Expo 푸시를 발송한다.
 *
 * - 필드는 직렬화 호환성을 위해 primitive(Long/String/Int/Boolean/List<Long>)만 사용한다.
 * - 수신자 결정(`recipientMemberIds`)은 이벤트 payload 에 미리 담아 두어 리스너에서 추가 조회를 하지 않도록 한다.
 */
sealed interface MeetupNotificationEvent {
    /** 첫 참여자가 들어왔을 때 개설자에게 발송. 오픈채팅 등록 여부로 템플릿이 달라진다. */
    data class FirstJoin(
        val meetupId: Long,
        val title: String,
        val hostMemberId: Long,
        val hasOpenChat: Boolean,
    ) : MeetupNotificationEvent

    /** 오픈채팅 최초 등록 시 현재 참여자(개설자 제외)에게 발송. */
    data class OpenChatRegistered(
        val meetupId: Long,
        val title: String,
        val recipientMemberIds: List<Long>,
    ) : MeetupNotificationEvent

    /** 일정 또는 장소 변경 시 현재 참여자(개설자 제외)에게 발송. */
    data class ScheduleChanged(
        val meetupId: Long,
        val meetAt: String,
        val placeName: String,
        val recipientMemberIds: List<Long>,
    ) : MeetupNotificationEvent

    /** 전체 취소 시 취소 직전 참여자(개설자 제외)에게 발송. */
    data class Canceled(
        val meetupId: Long,
        val title: String,
        val recipientMemberIds: List<Long>,
    ) : MeetupNotificationEvent

    /** 시작 1시간 전 리마인드. 스케줄러가 발행하고 현재 참여자 전원에게 발송. */
    data class UpcomingReminder(
        val meetupId: Long,
        val title: String,
        val recipientMemberIds: List<Long>,
    ) : MeetupNotificationEvent

    /** 참여자가 참여를 취소했을 때 개설자에게 현재 인원 수와 함께 발송. */
    data class ParticipantCanceled(
        val meetupId: Long,
        val hostMemberId: Long,
        val name: String,
        val currentCount: Int,
        val capacity: Int,
    ) : MeetupNotificationEvent
}
