package core.application.community.meetup.application.notification

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.notification.GatheringNotificationType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushOptions
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 모임 알림 발송 지점. 호출자는 트랜잭션 안에서 이 클래스를 거쳐 공통 알림함·푸시 창구로 기록한다.
 * 알림함에 저장되고 OS 푸시는 공통 모듈이 커밋 직후 1회 시도하며 실패하면 복구 주기가 이어서 처리한다.
 */
@Component
class MeetupNotificationDispatcher(
    private val pushCommand: InboxNotificationPushCommandUseCase,
    private val clock: Clock,
) {
    /** 첫 참여. 개설자 1인에게 발송. [openChatRegistered] 로 템플릿 분기. */
    fun notifyFirstJoin(
        meetup: Meetup,
        openChatRegistered: Boolean,
    ) {
        val type =
            if (openChatRegistered) {
                GatheringNotificationType.GATHERING_FIRST_JOIN_WITH_CHAT
            } else {
                GatheringNotificationType.GATHERING_FIRST_JOIN_NO_CHAT
            }
        val body =
            if (openChatRegistered) {
                "'${meetup.title}'에 첫 번째 참여자가 함께해요."
            } else {
                "'${meetup.title}'에 첫 번째 참여자가 함께해요. 오픈채팅 링크를 등록해 연락처를 공유해 보세요."
            }
        pushCommand.recordWithPush(
            recipientId = meetup.hostMemberId,
            notification =
                draft(
                    meetup = meetup,
                    type = type,
                    title = "모임에 첫 참여자가 생겼어요!",
                    body = body,
                    dedupKey = "meetup:${meetupIdValue(meetup)}:first-join",
                ),
            push = immediate(meetup),
        )
    }

    /** 오픈채팅 최초 등록. 기존 참여자 전원(개설자 제외)에게 발송. */
    fun notifyOpenChatRegistered(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        pushCommand.recordAllWithPush(
            recipientIds = recipientMemberIds,
            notification =
                draft(
                    meetup = meetup,
                    type = GatheringNotificationType.GATHERING_OPEN_CHAT_REGISTERED,
                    title = "오픈채팅 링크가 등록됐어요",
                    body = "'${meetup.title}' 모임의 오픈채팅에 참여해 보세요!",
                    dedupKey = "meetup:${meetupIdValue(meetup)}:open-chat",
                ),
            push = immediate(meetup),
        )
    }

    /** 일정 또는 장소 변경. 현재 참여자(개설자 제외). */
    fun notifyScheduleOrPlaceChanged(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        val meetAtLabel = meetup.meetAt.format(MEET_AT_FORMATTER)
        val meetAtEpoch = meetup.meetAt.atZone(KST).toEpochSecond()
        pushCommand.recordAllWithPush(
            recipientIds = recipientMemberIds,
            notification =
                draft(
                    meetup = meetup,
                    type = GatheringNotificationType.GATHERING_SCHEDULE_CHANGED,
                    title = "모임 일정·장소가 변경됐어요",
                    body = "$meetAtLabel, ${meetup.place.name}로 변경됐어요.",
                    dedupKey = "meetup:${meetupIdValue(meetup)}:schedule-changed:$meetAtEpoch",
                ),
            push = immediate(meetup),
        )
    }

    /** 전체 취소. 취소 직전 참여자 전원(개설자 제외). */
    fun notifyMeetupCanceled(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        pushCommand.recordAllWithPush(
            recipientIds = recipientMemberIds,
            notification =
                draft(
                    meetup = meetup,
                    type = GatheringNotificationType.GATHERING_CANCELED,
                    title = "모임이 취소됐어요",
                    body = "'${meetup.title}' 모임이 취소됐어요.",
                    dedupKey = "meetup:${meetupIdValue(meetup)}:canceled",
                ),
            push = InboxPushOptions.immediate(Instant.now(clock).plus(CANCELED_VALID_FOR)),
        )
    }

    /** 시작 1시간 전 리마인드. 현재 참여자 전원(개설자 포함). */
    fun notifyUpcomingReminder(
        meetup: Meetup,
        recipientMemberIds: Collection<MemberId>,
    ) {
        if (recipientMemberIds.isEmpty()) return
        pushCommand.recordAllWithPush(
            recipientIds = recipientMemberIds,
            notification =
                draft(
                    meetup = meetup,
                    type = GatheringNotificationType.GATHERING_UPCOMING_REMINDER,
                    category = InboxNotificationCategory.REMINDER,
                    title = "곧 모임이 시작돼요",
                    body = "1시간 뒤 '${meetup.title}' 모임이 시작돼요.",
                    dedupKey = "meetup:${meetupIdValue(meetup)}:reminder",
                ),
            push = immediate(meetup),
        )
    }

    /** 참여자 취소. 개설자에게 "N/CAP 명 남음" 안내. */
    fun notifyParticipantCanceled(
        meetup: Meetup,
        cancelerName: String,
        currentCount: Int,
    ) {
        val occurredAt = Instant.now(clock)
        pushCommand.recordWithPush(
            recipientId = meetup.hostMemberId,
            notification =
                draft(
                    meetup = meetup,
                    type = GatheringNotificationType.GATHERING_PARTICIPANT_CANCELED,
                    title = "참여자가 모임을 취소했어요",
                    body = "${cancelerName}님이 참여를 취소했어요. 지금 $currentCount/${meetup.capacity}명이에요.",
                    occurredAt = occurredAt,
                    // 참여 취소는 같은 모임에서도 여러 번 발생할 수 있으므로 시각으로 구분한다.
                    dedupKey = "meetup:${meetupIdValue(meetup)}:participant-canceled:${occurredAt.toEpochMilli()}",
                ),
            push = immediate(meetup),
        )
    }

    private fun draft(
        meetup: Meetup,
        type: GatheringNotificationType,
        title: String,
        body: String,
        dedupKey: String,
        category: InboxNotificationCategory = InboxNotificationCategory.RECEIVED,
        occurredAt: Instant = Instant.now(clock),
    ): InboxNotificationDraft =
        InboxNotificationDraft.of(
            type = type,
            category = category,
            target = InboxNotificationTarget(GatheringNotificationType.TARGET_TYPE, meetupIdValue(meetup)),
            title = title,
            body = body,
            occurredAt = occurredAt,
            dedupKey = dedupKey,
            pushRequested = true,
            payload = mapOf("meetupId" to meetupIdValue(meetup).toString()),
        )

    private fun immediate(meetup: Meetup): InboxPushOptions =
        InboxPushOptions.immediate(validUntil = meetup.meetAt.atZone(KST).toInstant())

    private fun meetupIdValue(meetup: Meetup): Long = requireNotNull(meetup.id) { "저장된 모임 id 가 null 일 수 없습니다" }.value

    companion object {
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")
        private val MEET_AT_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 HH:mm")

        /** 전체 취소 알림은 시작 시각이 지났을 수도 있으므로 하루 동안 유효. */
        private val CANCELED_VALID_FOR: Duration = Duration.ofDays(1)
    }
}
