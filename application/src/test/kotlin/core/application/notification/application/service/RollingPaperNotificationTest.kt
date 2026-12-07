package core.application.notification.application.service

import core.application.notification.application.event.RollingPaperNotificationListener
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
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.scheduling.annotation.Async
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

class RollingPaperNotificationTest {
    private val recipients = mock(RollingPaperRecipientPersistencePort::class.java)
    private val tokens = mock(NotificationPersistencePort::class.java)
    private val expo = mock(ExpoPushClient::class.java)
    private val listener = RollingPaperNotificationListener(recipients, AbsenceReasonPushService(tokens, expo))

    private val cohort = CohortId(19)
    private val receiver = 100L
    private val paperId = 7L

    private fun event(
        receiverMemberId: Long? = receiver,
        replyToId: Long? = null,
    ) = RollingPaperWrittenEvent(
        rollingPaperId = paperId,
        cohortId = cohort,
        senderParticipantId = 1L,
        receiverParticipantId = 2L,
        senderMemberId = 50L,
        receiverMemberId = receiverMemberId,
        senderName = "보낸사람",
        replyToId = replyToId,
    )

    @Test
    fun `외부인(받는 회원 없음)이면 디퍼 확인·토큰 조회·발송 모두 하지 않는다`() {
        listener.onWritten(event(receiverMemberId = null))

        verifyNoInteractions(recipients, tokens, expo)
    }

    @Test
    fun `받는 회원이 현재 기수 디퍼가 아니면 발송하지 않는다`() {
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(false)

        listener.onWritten(event())

        verify(recipients).isRecipient(MemberId(receiver), cohort)
        verifyNoInteractions(tokens, expo)
    }

    @Test
    fun `답장이 아니면 도착 알림을 받는 사람 기기에 보내고 data 에 type·rollingPaperId 가 담긴다`() {
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))
        val type = NotificationMessageType.ROLLING_PAPER_RECEIVED

        listener.onWritten(event(replyToId = null))

        verify(expo).sendBatch(
            listOf("device"),
            type.title,
            type.format(emptyMap()),
            mapOf("rollingPaperId" to paperId, "type" to type.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )
    }

    @Test
    fun `답장이면 답장 알림을 보낸다`() {
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))
        val type = NotificationMessageType.ROLLING_PAPER_REPLIED

        listener.onWritten(event(replyToId = 3L))

        verify(expo).sendBatch(
            listOf("device"),
            type.title,
            type.format(emptyMap()),
            mapOf("rollingPaperId" to paperId, "type" to type.name),
            ExpoPriority.NORMAL,
            retryTransport = false,
        )
    }

    @Test
    fun `발송(expo) 중 예외가 나도 리스너 밖으로 전파되지 않는다`() {
        given(recipients.isRecipient(MemberId(receiver), cohort)).willReturn(true)
        given(tokens.findTokensForRecipients(listOf(MemberId(receiver)))).willReturn(listOf("device"))
        given(
            expo.sendBatch(
                listOf("device"),
                NotificationMessageType.ROLLING_PAPER_RECEIVED.title,
                NotificationMessageType.ROLLING_PAPER_RECEIVED.format(emptyMap()),
                mapOf("rollingPaperId" to paperId, "type" to NotificationMessageType.ROLLING_PAPER_RECEIVED.name),
                ExpoPriority.NORMAL,
                retryTransport = false,
            ),
        ).willThrow(RuntimeException("expo down"))

        assertThatCode { listener.onWritten(event()) }.doesNotThrowAnyException()
    }

    @Test
    fun `디퍼 확인(DB) 중 예외가 나도 리스너 밖으로 전파되지 않는다`() {
        given(recipients.isRecipient(MemberId(receiver), cohort)).willThrow(RuntimeException("db down"))

        assertThatCode { listener.onWritten(event()) }.doesNotThrowAnyException()
        verifyNoInteractions(tokens, expo)
    }

    @Test
    fun `onWritten 은 커밋 후 비동기로 실행된다(@Async + AFTER_COMMIT) — @EventListener 로 바뀌는 회귀 방지`() {
        val method =
            RollingPaperNotificationListener::class.java
                .getDeclaredMethod("onWritten", RollingPaperWrittenEvent::class.java)

        assertThat(method.isAnnotationPresent(Async::class.java)).isTrue()
        val transactional = method.getAnnotation(TransactionalEventListener::class.java)
        assertThat(transactional).isNotNull()
        assertThat(transactional.phase).isEqualTo(TransactionPhase.AFTER_COMMIT)
    }
}
