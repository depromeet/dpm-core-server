package core.application.notification.application.event

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.TeamNudgeService
import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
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
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperTeamNudgeListenerTest {
    private val service = mock(TeamNudgeService::class.java)

    private val event =
        RollingPaperWrittenEvent(
            rollingPaperId = 100L,
            cohortId = CohortId(19),
            senderParticipantId = 11L,
            receiverParticipantId = 12L,
            senderMemberId = 1L,
            receiverMemberId = 2L,
            senderName = "보낸사람",
            replyToId = null,
        )

    private fun properties(
        start: String,
        end: String,
    ) = RollingPaperEventProperties(
        OffsetDateTime.parse(start),
        OffsetDateTime.parse(end),
    )

    private fun listenerAt(
        now: String,
        properties: RollingPaperEventProperties,
    ) = RollingPaperTeamNudgeListener(service, properties, Clock.fixed(Instant.parse(now), ZoneOffset.UTC))

    @Test
    fun `이벤트 기간 안이면 판정 서비스를 호출한다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z", properties("2026-12-14T00:00:00+09:00", "2027-01-01T00:00:00+09:00"))

        listener.onWritten(event)

        verify(service).handleWritten(event)
    }

    @Test
    fun `이벤트 기간 밖이면 판정 서비스를 호출하지 않는다`() {
        val listener = listenerAt("2026-12-10T00:00:00Z", properties("2026-12-14T00:00:00+09:00", "2027-01-01T00:00:00+09:00"))

        listener.onWritten(event)

        verifyNoInteractions(service)
    }

    @Test
    fun `판정 중 예외가 나도 리스너 밖으로 전파되지 않는다`() {
        val listener = listenerAt("2026-12-20T00:00:00Z", properties("2026-12-14T00:00:00+09:00", "2027-01-01T00:00:00+09:00"))
        given(service.handleWritten(event)).willThrow(RuntimeException("boom"))

        assertThatCode { listener.onWritten(event) }.doesNotThrowAnyException()
    }

    @Test
    fun `onWritten 은 @Async + AFTER_COMMIT 로 선언돼 있다`() {
        val method =
            RollingPaperTeamNudgeListener::class.java
                .getDeclaredMethod("onWritten", RollingPaperWrittenEvent::class.java)

        assertThat(method.isAnnotationPresent(Async::class.java)).isTrue()
        val transactional = method.getAnnotation(TransactionalEventListener::class.java)
        assertThat(transactional).isNotNull()
        assertThat(transactional.phase).isEqualTo(TransactionPhase.AFTER_COMMIT)
    }
}
