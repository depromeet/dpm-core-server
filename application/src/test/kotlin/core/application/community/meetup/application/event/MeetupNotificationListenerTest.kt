package core.application.community.meetup.application.event

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.community.meetup.event.MeetupNotificationEvent
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.persistence.expo.ExpoPriority
import core.persistence.expo.ExpoPushClient
import core.persistence.expo.ExpoPushTicket
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions

/**
 * 모임 알림 리스너 단위 테스트.
 *
 * 각 이벤트 타입마다 - 템플릿 선택, 수신자, variables 치환, data payload - 가
 * [AbsenceReasonPushService] 호출로 올바르게 전달되는지 확인한다.
 */
class MeetupNotificationListenerTest {
    private val tokens = mock(NotificationPersistencePort::class.java)
    private val expo = mock(ExpoPushClient::class.java)
    private val listener = MeetupNotificationListener(AbsenceReasonPushService(tokens, expo))

    private val hostId = MemberId(10)
    private val recipientA = MemberId(20)
    private val recipientB = MemberId(30)
    private val meetupId = 999L

    @Test
    fun `첫 참여 알림은 오픈채팅 미등록 시 NO_CHAT 템플릿으로 개설자에게 발송된다`() {
        val type = NotificationMessageType.MEETUP_FIRST_JOIN_NO_CHAT
        val devices = listOf("host-device")
        val body = type.format(mapOf("title" to "포폴 모임"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(hostId))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(listOf(ExpoPushTicket("ok")))

        listener.onFirstJoin(MeetupNotificationEvent.FirstJoin(meetupId, "포폴 모임", hostId.value, hasOpenChat = false))

        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `첫 참여 알림은 오픈채팅 등록 시 WITH_CHAT 템플릿으로 발송된다`() {
        val type = NotificationMessageType.MEETUP_FIRST_JOIN_WITH_CHAT
        val devices = listOf("host-device")
        val body = type.format(mapOf("title" to "포폴 모임"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(hostId))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(listOf(ExpoPushTicket("ok")))

        listener.onFirstJoin(MeetupNotificationEvent.FirstJoin(meetupId, "포폴 모임", hostId.value, hasOpenChat = true))

        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `오픈채팅 등록 알림은 참여자 전원에게 발송된다`() {
        val type = NotificationMessageType.MEETUP_OPEN_CHAT_REGISTERED
        val recipients = listOf(recipientA, recipientB)
        val devices = listOf("a", "b")
        val body = type.format(mapOf("title" to "모임명"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(recipients)).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(devices.map { ExpoPushTicket("ok") })

        listener.onOpenChatRegistered(
            MeetupNotificationEvent.OpenChatRegistered(
                meetupId = meetupId,
                title = "모임명",
                recipientMemberIds = recipients.map { it.value },
            ),
        )

        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `일정 변경 알림은 meetAt과 placeName을 치환해 발송된다`() {
        val type = NotificationMessageType.MEETUP_SCHEDULE_CHANGED
        val devices = listOf("a")
        val body = type.format(mapOf("meetAt" to "2월 1일 19:00", "placeName" to "강남 스벅"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(recipientA))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(listOf(ExpoPushTicket("ok")))

        listener.onScheduleChanged(
            MeetupNotificationEvent.ScheduleChanged(
                meetupId = meetupId,
                meetAt = "2월 1일 19:00",
                placeName = "강남 스벅",
                recipientMemberIds = listOf(recipientA.value),
            ),
        )

        assertThat(body).contains("2월 1일 19:00", "강남 스벅")
        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `취소 알림은 참여자 전원에게 발송된다`() {
        val type = NotificationMessageType.MEETUP_CANCELED
        val devices = listOf("a")
        val body = type.format(mapOf("title" to "모임명"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(recipientA))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(listOf(ExpoPushTicket("ok")))

        listener.onCanceled(
            MeetupNotificationEvent.Canceled(
                meetupId = meetupId,
                title = "모임명",
                recipientMemberIds = listOf(recipientA.value),
            ),
        )

        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `리마인드 알림은 참여자 전원에게 발송된다`() {
        val type = NotificationMessageType.MEETUP_UPCOMING_REMINDER
        val devices = listOf("h", "a")
        val body = type.format(mapOf("title" to "포폴 모임"))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(hostId, recipientA))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(devices.map { ExpoPushTicket("ok") })

        listener.onUpcomingReminder(
            MeetupNotificationEvent.UpcomingReminder(
                meetupId = meetupId,
                title = "포폴 모임",
                recipientMemberIds = listOf(hostId.value, recipientA.value),
            ),
        )

        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `참여자 취소 알림은 이름과 현재 수를 치환해 개설자에게 발송된다`() {
        val type = NotificationMessageType.MEETUP_PARTICIPANT_CANCELED
        val devices = listOf("h")
        val body = type.format(mapOf("name" to "디퍼A", "currentCount" to 1, "capacity" to 4))
        val payload = mapOf("type" to type.name, "meetupId" to meetupId)
        given(tokens.findTokensForRecipients(listOf(hostId))).willReturn(devices)
        given(expo.sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false))
            .willReturn(listOf(ExpoPushTicket("ok")))

        listener.onParticipantCanceled(
            MeetupNotificationEvent.ParticipantCanceled(
                meetupId = meetupId,
                hostMemberId = hostId.value,
                name = "디퍼A",
                currentCount = 1,
                capacity = 4,
            ),
        )

        assertThat(body).contains("디퍼A", "1/4")
        verify(expo).sendBatch(devices, type.title, body, payload, ExpoPriority.NORMAL, retryTransport = false)
    }

    @Test
    fun `수신자 목록이 비어 있으면 Expo 호출 자체를 하지 않는다`() {
        listener.onOpenChatRegistered(
            MeetupNotificationEvent.OpenChatRegistered(
                meetupId = meetupId,
                title = "모임명",
                recipientMemberIds = emptyList(),
            ),
        )

        verifyNoInteractions(tokens, expo)
    }
}
