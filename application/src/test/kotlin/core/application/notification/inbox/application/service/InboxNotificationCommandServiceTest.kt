package core.application.notification.inbox.application.service

import core.application.support.FakeInboxNotificationPersistencePort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

/** 트랜잭션 참여·롤백·실제 중복 키 동작은 InboxNotificationMySqlIntegrationTest 에서 검증한다. */
class InboxNotificationCommandServiceTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val port = FakeInboxNotificationPersistencePort()
    private val service = InboxNotificationCommandService(port, MutableClock(now))

    @Test
    fun `단일 수신자에게 알림 한 건을 기록한다`() {
        service.record(MemberId(1), draft(occurredAt = now, dedupKey = "coffee-chat:request:31:received", payload = mapOf("round" to "1")))

        val saved = port.all().single()
        assertThat(saved.recipientId).isEqualTo(MemberId(1))
        assertThat(saved.type).isEqualTo("COFFEE_CHAT_REQUEST_RECEIVED")
        assertThat(saved.target.id).isEqualTo(1L)
        assertThat(saved.payload).containsEntry("round", "1")
        assertThat(saved.isRead).isFalse()
    }

    @Test
    fun `여러 수신자에게는 수신자마다 한 건씩 기록하고 같은 회원이 반복돼도 한 건만 만든다`() {
        service.recordAll(
            listOf(MemberId(3), MemberId(1), MemberId(3), MemberId(2)),
            draft(occurredAt = now, dedupKey = "gathering:cancelled:7"),
        )

        assertThat(port.all().map { it.recipientId.value }).containsExactlyInAnyOrder(1L, 2L, 3L)
    }

    @Test
    fun `같은 사건을 다시 기록해도 수신자별 한 건만 남고 처음 내용을 유지한다`() {
        service.recordAll(listOf(MemberId(1), MemberId(2)), draft(occurredAt = now, dedupKey = "gathering:cancelled:7", title = "처음"))
        service.recordAll(listOf(MemberId(2), MemberId(3)), draft(occurredAt = now.plusSeconds(60), dedupKey = "gathering:cancelled:7", title = "재처리"))

        assertThat(port.all()).hasSize(3)
        assertThat(port.all().first { it.recipientId == MemberId(2) }.title).isEqualTo("처음")
        assertThat(port.all().first { it.recipientId == MemberId(3) }.title).isEqualTo("재처리")
    }

    @Test
    fun `푸시를 요청하지 않은 알림도 알림함에는 그대로 저장한다`() {
        service.record(MemberId(1), draft(occurredAt = now, dedupKey = "k:in-app", pushRequested = false))
        service.record(MemberId(1), draft(occurredAt = now, dedupKey = "k:push", pushRequested = true))

        assertThat(port.all().map { it.pushRequested }).containsExactly(false, true)
    }

    @Test
    fun `수신자가 없으면 아무것도 기록하지 않고 잘못된 수신자 ID 는 거절한다`() {
        service.recordAll(emptyList(), draft(occurredAt = now, dedupKey = "k"))
        assertThat(port.all()).isEmpty()

        assertThatThrownBy { service.record(MemberId(0), draft(occurredAt = now, dedupKey = "k")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(port.all()).isEmpty()
    }
}
