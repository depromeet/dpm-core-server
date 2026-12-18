package core.application.notification.application.event

import core.application.notification.application.service.AbsenceReasonPushService
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.TeamNudgeService
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.persistence.expo.ExpoPriority
import core.persistence.expo.ExpoPushClient
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.scheduling.annotation.Async
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 통합 리스너([RollingPaperPushListener]) 검증.
 * 같은 글에서 ① 도착·답장(#771) → ② 팀 격려(#773) 순으로 발송하며, ① 실패가 ②를 막지 않고,
 * 기간(OPEN) 가드는 ②에만 적용된다. 도착은 실제 발송기([AbsenceReasonPushService])로, 격려 판정은 mock 으로 확인한다.
 */
class RollingPaperPushListenerTest {
    private val recipients = mock(RollingPaperRecipientPersistencePort::class.java)
    private val tokens = mock(NotificationPersistencePort::class.java)
    private val expo = mock(ExpoPushClient::class.java)
    private val pushes = AbsenceReasonPushService(tokens, expo)
    private val teamNudgeService = mock(TeamNudgeService::class.java)

    private val cohort = CohortId(19)
    private val receiver = 100L
    private val paperId = 7L

    private val openProperties =
        RollingPaperEventProperties(
            OffsetDateTime.parse("2026-12-14T00:00:00+09:00"),
            OffsetDateTime.parse("2027-01-01T00:00:00+09:00"),
        )

    private fun listenerAt(
        now: String,
        properties: RollingPaperEventProperties = openProperties,
    ) = RollingPaperPushListener(
        recipients,
        pushes,
        teamNudgeService,
        properties,
        Clock.fixed(Instant.parse(now), ZoneOffset.UTC),
    )

    private fun event(
        receiverMemberId: Long? = receiver,
        replyToId: Long? = null,
        fromGift: Boolean = false,
    ) = RollingPaperWrittenEvent(
        rollingPaperId = paperId,
        cohortId = cohort,
        senderParticipantId = 1L,
        receiverParticipantId = 2L,
        senderMemberId = 50L,
        receiverMemberId = receiverMemberId,
        senderName = "보낸사람",
        replyToId = replyToId,
        fromGift = fromGift,
    )

    private fun arrivalSend(type: NotificationMessageType) =
        verify(expo).sendBatch(
            listOf("device"),
            type.title,
            type.format(emptyMap()),
            mapOf("rollingPaperId" to paperId, "type" to type.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )

    @Test
    fun `도착 발송이 팀 격려 판정보다 먼저 호출된다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))
        val e = event()

        listener.onWritten(e)

        val inOrder = inOrder(expo, teamNudgeService)
        inOrder.verify(expo).sendBatch(
            listOf("device"),
            NotificationMessageType.ROLLING_PAPER_RECEIVED.title,
            NotificationMessageType.ROLLING_PAPER_RECEIVED.format(emptyMap()),
            mapOf("rollingPaperId" to paperId, "type" to NotificationMessageType.ROLLING_PAPER_RECEIVED.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )
        inOrder.verify(teamNudgeService).handleWritten(e)
    }

    @Test
    fun `도착 발송이 예외를 던져도 팀 격려 판정이 실행된다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        given(recipients.isRecipient(MemberId(receiver), cohort)).willThrow(RuntimeException("db down"))
        val e = event()

        assertThatCode { listener.onWritten(e) }.doesNotThrowAnyException()

        verify(teamNudgeService).handleWritten(e)
    }

    @Test
    fun `이벤트 기간 밖이면 격려는 생략하고 도착 알림은 보낸다`() {
        val listener = listenerAt("2026-12-10T00:00:00Z") // start(12/14 KST) 이전
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))

        listener.onWritten(event())

        arrivalSend(NotificationMessageType.ROLLING_PAPER_RECEIVED)
        verifyNoInteractions(teamNudgeService)
    }

    @Test
    fun `받는 사람이 외부인이면 도착 알림은 보내지 않는다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")

        listener.onWritten(event(receiverMemberId = null))

        verifyNoInteractions(recipients, expo)
    }

    @Test
    fun `받는 회원이 현재 기수 디퍼가 아니면 도착 알림을 보내지 않는다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(false)

        listener.onWritten(event())

        verify(recipients).isRecipient(MemberId(receiver), cohort)
        verifyNoInteractions(expo)
    }

    @Test
    fun `답장이면 답장 알림을 보낸다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))

        listener.onWritten(event(replyToId = 3L))

        arrivalSend(NotificationMessageType.ROLLING_PAPER_REPLIED)
    }

    @Test
    fun `팀 격려 판정 중 예외가 나도 리스너 밖으로 전파되지 않는다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(false) // 도착은 생략
        val e = event()
        given(teamNudgeService.handleWritten(e)).willThrow(RuntimeException("boom"))

        assertThatCode { listener.onWritten(e) }.doesNotThrowAnyException()
    }

    @Test
    fun `fromGift 글은 도착 알림을 보내지 않지만 팀 격려는 그대로 실행된다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z")
        val e = event(fromGift = true)

        listener.onWritten(e)

        // 받는 사람이 디퍼인지도 묻지 않고 도착 발송을 건너뛴다
        verifyNoInteractions(recipients, expo)
        verify(teamNudgeService).handleWritten(e)
    }

    @Test
    fun `onWritten 은 @Async + AFTER_COMMIT 로 선언돼 있다`() {
        val method =
            RollingPaperPushListener::class.java
                .getDeclaredMethod("onWritten", RollingPaperWrittenEvent::class.java)

        assertThat(method.isAnnotationPresent(Async::class.java)).isTrue()
        val transactional = method.getAnnotation(TransactionalEventListener::class.java)
        assertThat(transactional).isNotNull()
        assertThat(transactional.phase).isEqualTo(TransactionPhase.AFTER_COMMIT)
    }
}
