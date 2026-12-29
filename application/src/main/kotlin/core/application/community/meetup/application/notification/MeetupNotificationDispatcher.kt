package core.application.community.meetup.application.notification

import core.domain.community.meetup.aggregate.Meetup
import core.domain.member.vo.MemberId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 모임 알림 발송 지점(stub).
 *
 * 이 PR 에서는 호출 시점만 로그로 찍는 placeholder 이며, 실제 발송 로직(이벤트 발행 + 리스너)은
 * 후속 PR에서 추가한다. 메서드 시그니처는 후속 PR의 실제 구현과 동일하게 유지해
 * Service 호출부가 변경되지 않도록 한다.
 *
 * 수신자 결정은 **호출부(서비스)** 에서 미리 해 둔 뒤 payload 로 넘긴다.
 */
@Component
class MeetupNotificationDispatcher {
    private val logger = LoggerFactory.getLogger(javaClass)

    /** 첫 참여. 개설자 1인에게 발송. [openChatRegistered] 로 템플릿 분기. */
    fun notifyFirstJoin(
        meetup: Meetup,
        openChatRegistered: Boolean,
    ) {
        logger.debug(
            "stub notifyFirstJoin: meetupId={} hostMemberId={} openChatRegistered={}",
            meetup.id?.value,
            meetup.hostMemberId.value,
            openChatRegistered,
        )
    }

    /** 오픈채팅 최초 등록. 기존 참여자 전원(개설자 제외)에게 발송. */
    fun notifyOpenChatRegistered(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        logger.debug(
            "stub notifyOpenChatRegistered: meetupId={} recipients={}",
            meetup.id?.value,
            recipientMemberIds.size,
        )
    }

    /** 일정 또는 장소 변경. 현재 참여자(개설자 제외). */
    fun notifyScheduleOrPlaceChanged(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        logger.debug(
            "stub notifyScheduleOrPlaceChanged: meetupId={} recipients={}",
            meetup.id?.value,
            recipientMemberIds.size,
        )
    }

    /** 전체 취소. 취소 직전 참여자 전원(개설자 제외). */
    fun notifyMeetupCanceled(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        logger.debug(
            "stub notifyMeetupCanceled: meetupId={} recipients={}",
            meetup.id?.value,
            recipientMemberIds.size,
        )
    }

    /** 참여자 취소. 개설자에게 "N/CAP 명 남음" 안내. */
    fun notifyParticipantCanceled(
        meetup: Meetup,
        cancelerName: String,
        currentCount: Int,
    ) {
        logger.debug(
            "stub notifyParticipantCanceled: meetupId={} hostMemberId={} currentCount={}/{}",
            meetup.id?.value,
            meetup.hostMemberId.value,
            currentCount,
            meetup.capacity,
        )
    }
}
