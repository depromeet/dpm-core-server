package core.domain.community.meetup.notification

import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationType

/** 모임 영역의 알림 유형. 유형이 늘어도 공통 enum 을 건드리지 않도록 영역 안에서 선언한다. */
enum class GatheringNotificationType : InboxNotificationType {
    /** 첫 참여자가 왔고 아직 오픈채팅이 등록되지 않음. 개설자에게 등록 유도. */
    GATHERING_FIRST_JOIN_NO_CHAT,

    /** 첫 참여자가 왔고 오픈채팅이 이미 등록됨. 개설자에게 안내만. */
    GATHERING_FIRST_JOIN_WITH_CHAT,

    /** 개설자가 오픈채팅을 처음 등록함. 현재 참여자(개설자 제외) 에게 안내. */
    GATHERING_OPEN_CHAT_REGISTERED,

    /** 일정 또는 장소가 변경됨. 현재 참여자(개설자 제외) 에게 안내. */
    GATHERING_SCHEDULE_CHANGED,

    /** 모임이 전체 취소됨. 취소 직전 참여자(개설자 제외) 에게 안내. */
    GATHERING_CANCELED,

    /** 참여자가 참여를 취소함. 개설자에게 현재 인원 안내. */
    GATHERING_PARTICIPANT_CANCELED,

    /** 모임 시작 1시간 전 리마인더. 현재 참여자 전원(개설자 포함). */
    GATHERING_UPCOMING_REMINDER,
    ;

    override val area: InboxNotificationArea = InboxNotificationArea.GATHERING
    override val code: String get() = name

    companion object {
        /** 모임 영역의 알림이 가리키는 원본 종류 이름. */
        const val TARGET_TYPE: String = "GATHERING"
    }
}
