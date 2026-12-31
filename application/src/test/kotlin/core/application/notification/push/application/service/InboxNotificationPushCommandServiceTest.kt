package core.application.notification.push.application.service

import core.application.support.FakeInboxPushDeliveryPersistencePort
import core.application.support.FakeInboxPushNotificationStore
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.member.vo.MemberId
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushOptions
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** 호출자 트랜잭션 참여·롤백과 실제 INSERT ... SELECT 의 중복 무시는 MySQL 통합 테스트에서 검증한다. */
class InboxNotificationPushCommandServiceTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val validUntil = now.plus(Duration.ofHours(2))
    private val notifications = FakeInboxPushNotificationStore()
    private val deliveries = FakeInboxPushDeliveryPersistencePort(notifications)
    private val dispatched = mutableListOf<List<InboxPushDeliveryId>>()
    private val service =
        InboxNotificationPushCommandService(
            inboxNotificationCommandUseCase = notifications,
            inboxPushDeliveryPersistencePort = deliveries,
            immediateDispatch = { ids -> dispatched += ids },
            clock = MutableClock(now),
        )

    @Test
    fun `푸시를 함께 요청하면 알림과 발송 작업을 한 건씩 만들고 커밋 후 즉시 시도를 예약한다`() {
        service.recordWithPush(MemberId(1), pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))

        val notification = notifications.all().single()
        val delivery = deliveries.deliveries().single()
        assertThat(delivery.notificationId).isEqualTo(notification.id)
        assertThat(delivery.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
        assertThat(delivery.validUntil).isEqualTo(validUntil)
        assertThat(delivery.nextAttemptAt).isEqualTo(now)
        assertThat(delivery.attemptCount).isZero()
        assertThat(dispatched).containsExactly(listOf(delivery.id))
    }

    @Test
    fun `여러 수신자에게는 수신자마다 작업을 하나씩 만들고 같은 회원이 반복돼도 하나만 만든다`() {
        service.recordAllWithPush(
            listOf(MemberId(3), MemberId(1), MemberId(3), MemberId(2)),
            pushDraft("gathering:7:cancelled"),
            InboxPushOptions.immediate(validUntil),
        )

        assertThat(notifications.all().map { it.recipientId.value }).containsExactlyInAnyOrder(1L, 2L, 3L)
        assertThat(deliveries.deliveries()).hasSize(3)
        assertThat(dispatched.single()).containsExactlyInAnyOrderElementsOf(deliveries.deliveries().map { it.id })
    }

    @Test
    fun `같은 사건을 다시 기록해도 발송 작업이 늘지 않고 처음 값을 유지한다`() {
        service.recordAllWithPush(listOf(MemberId(1), MemberId(2)), pushDraft("gathering:7:cancelled"), InboxPushOptions.immediate(validUntil))
        service.recordAllWithPush(
            listOf(MemberId(2), MemberId(3)),
            pushDraft("gathering:7:cancelled"),
            InboxPushOptions.immediate(validUntil.plusSeconds(600)),
        )

        assertThat(deliveries.deliveries()).hasSize(3)
        val second = deliveries.deliveries().single { notifications.byId(it.notificationId)!!.recipientId == MemberId(2) }
        assertThat(second.validUntil).isEqualTo(validUntil)
    }

    @Test
    fun `이미 처리가 끝난 작업은 같은 사건을 다시 기록해도 즉시 시도 대상이 되지 않는다`() {
        service.recordWithPush(MemberId(1), pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
        val id = deliveries.deliveries().single().id
        deliveries.claim(id, "claim", now, now.plusSeconds(120))
        deliveries.finish(id, "claim", InboxPushDeliveryStatus.COMPLETED, now)
        dispatched.clear()

        service.recordWithPush(MemberId(1), pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))

        assertThat(deliveries.deliveries()).hasSize(1)
        assertThat(dispatched).isEmpty()
    }

    @Test
    fun `예약 발송은 예약 시각을 첫 시도 시각으로 두고 즉시 시도하지 않는다`() {
        val sendAt = now.plus(Duration.ofMinutes(30))

        service.recordWithPush(
            MemberId(1),
            pushDraft("coffee-chat:request:31:remind"),
            InboxPushOptions.scheduled(sendAt = sendAt, validUntil = validUntil),
        )

        val delivery = deliveries.deliveries().single()
        assertThat(delivery.nextAttemptAt).isEqualTo(sendAt)
        assertThat(delivery.validUntil).isEqualTo(validUntil)
        assertThat(dispatched).isEmpty()
    }

    @Test
    fun `푸시를 요청하지 않은 알림으로는 호출할 수 없고 아무것도 기록하지 않는다`() {
        val notification = draft(occurredAt = now, dedupKey = "coffee-chat:request:31:requested", pushRequested = false)

        assertThatThrownBy { service.recordWithPush(MemberId(1), notification, InboxPushOptions.immediate(validUntil)) }
            .isInstanceOf(IllegalArgumentException::class.java)

        assertThat(notifications.all()).isEmpty()
        assertThat(deliveries.deliveries()).isEmpty()
        assertThat(dispatched).isEmpty()
    }

    @Test
    fun `먼저 푸시 없이 기록된 알림은 나중에 푸시와 함께 다시 기록해도 작업을 만들지 않는다`() {
        notifications.record(MemberId(1), draft(occurredAt = now, dedupKey = "coffee-chat:request:31:requested"))

        service.recordWithPush(MemberId(1), pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))

        assertThat(notifications.all()).hasSize(1)
        assertThat(deliveries.deliveries()).isEmpty()
        assertThat(dispatched).isEmpty()
    }

    @Test
    fun `수신자가 없으면 아무것도 하지 않는다`() {
        service.recordAllWithPush(emptyList(), pushDraft("gathering:7:cancelled"), InboxPushOptions.immediate(validUntil))

        assertThat(notifications.all()).isEmpty()
        assertThat(deliveries.deliveries()).isEmpty()
        assertThat(dispatched).isEmpty()
    }

    @Test
    fun `예약 발송의 유효 시간은 발송 시각보다 뒤여야 한다`() {
        assertThatThrownBy { InboxPushOptions.scheduled(sendAt = validUntil, validUntil = validUntil) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun pushDraft(dedupKey: String) =
        draft(
            type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
            occurredAt = now,
            dedupKey = dedupKey,
            pushRequested = true,
        )
}
