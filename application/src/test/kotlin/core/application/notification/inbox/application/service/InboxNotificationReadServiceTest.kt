package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InboxNotificationNotFoundException
import core.application.support.FakeInboxNotificationPersistencePort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.vo.InboxNotificationId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class InboxNotificationReadServiceTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val clock = MutableClock(now)
    private val port = FakeInboxNotificationPersistencePort()
    private val service = InboxNotificationReadService(port, clock)
    private val me = MemberId(1)
    private val other = MemberId(2)

    private fun record(
        recipient: MemberId,
        occurredAt: Instant = now,
    ): InboxNotificationId {
        port.insertIfAbsent(listOf(recipient), draft(occurredAt = occurredAt, dedupKey = "k${port.all().size}"), now)
        return port.all().last().id
    }

    @Test
    fun `본인 알림을 읽음으로 바꾸고 다시 요청해도 처음 읽은 시각을 유지한다`() {
        val id = record(me)

        service.markAsRead(me, id)
        clock.now = now.plusSeconds(600)
        service.markAsRead(me, id)

        assertThat(port.all().single().readAt).isEqualTo(now)
    }

    @Test
    fun `다른 회원의 알림과 없는 알림은 같은 예외로 거절하고 상태를 바꾸지 않는다`() {
        val othersId = record(other)

        assertThatThrownBy { service.markAsRead(me, othersId) }.isInstanceOf(InboxNotificationNotFoundException::class.java)
        assertThatThrownBy { service.markAsRead(me, InboxNotificationId(999)) }.isInstanceOf(InboxNotificationNotFoundException::class.java)

        assertThat(port.all().single().readAt).isNull()
    }

    @Test
    fun `보관 기간이 지난 알림은 읽음 처리할 수 없고 경계 시각의 알림은 처리한다`() {
        val expired = record(me, occurredAt = now.minus(InboxNotification.RETENTION).minus(Duration.ofNanos(1_000)))
        val boundary = record(me, occurredAt = now.minus(InboxNotification.RETENTION))

        assertThatThrownBy { service.markAsRead(me, expired) }.isInstanceOf(InboxNotificationNotFoundException::class.java)
        service.markAsRead(me, boundary)

        assertThat(port.all().first { it.id == expired }.readAt).isNull()
        assertThat(port.all().first { it.id == boundary }.readAt).isEqualTo(now)
    }

    @Test
    fun `읽은 시각은 마이크로초까지만 남긴다`() {
        val id = record(me)
        clock.now = Instant.parse("2026-12-29T03:00:00.123456789Z")

        service.markAsRead(me, id)

        assertThat(port.all().single().readAt).isEqualTo(Instant.parse("2026-12-29T03:00:00.123456Z"))
    }
}
