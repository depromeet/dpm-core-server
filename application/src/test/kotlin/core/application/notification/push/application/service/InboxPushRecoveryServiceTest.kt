package core.application.notification.push.application.service

import core.application.support.FakeInboxPushDeliveryPersistencePort
import core.application.support.FakeInboxPushNotificationStore
import core.application.support.FakeInboxPushProvider
import core.application.support.FakeNotificationTokenPort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.InboxPushTestSupport
import core.application.support.MutableClock
import core.domain.member.vo.MemberId
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushSendResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class InboxPushRecoveryServiceTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val validUntil = now.plus(Duration.ofHours(6))
    private val clock = MutableClock(now)
    private val notifications = FakeInboxPushNotificationStore()
    private val deliveries = FakeInboxPushDeliveryPersistencePort(notifications)
    private val tokens = FakeNotificationTokenPort()
    private val provider = FakeInboxPushProvider()
    private val processor =
        InboxPushDeliveryProcessor(
            inboxPushDeliveryPersistencePort = deliveries,
            notificationPersistencePort = tokens,
            memberPersistencePort = InboxPushTestSupport.members(),
            inboxPushProviderPort = provider,
            guards = emptyList(),
            transactionTemplate = InboxPushTestSupport.transactionTemplate(),
            clock = clock,
        )
    private val recovery = InboxPushRecoveryService(deliveries, processor, clock)

    @Test
    fun `커밋 뒤 즉시 시도가 실행되지 못한 작업을 복구 주기가 보낸다`() {
        val id = delivery(member = 1)

        val attempted = recovery.processDue()

        assertThat(attempted).isEqualTo(1)
        assertThat(provider.sentTokens).containsExactly("token-1")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `예약 발송은 발송 시각 전에는 보내지 않고 시각이 되면 같은 경로로 보낸다`() {
        val sendAt = now.plus(Duration.ofMinutes(30))
        val id = delivery(member = 1, firstAttemptAt = sendAt)

        clock.now = sendAt.minusMillis(1)
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).isEmpty()

        clock.now = sendAt
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sentTokens).containsExactly("token-1")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `재시도 시각이 된 작업을 다시 보낸다`() {
        val id = delivery(member = 1)
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        recovery.processDue()
        provider.sendResult = null

        assertThat(recovery.processDue()).isZero()
        clock.now = now.plus(Duration.ofMinutes(1))
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(2)
        assertThat(deliveries.devices().single().status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `선점한 실행자가 결과를 남기지 못한 작업은 선점이 만료된 뒤에 이어받고 다시 보내지 않는다`() {
        val id = delivery(member = 1)
        deliveries.recordFailures = 3
        recovery.processDue()

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE).minusMillis(1)
        assertThat(recovery.processDue()).isZero()

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries.devices().single().status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `공급자가 요청을 받지 못하면 남은 작업의 시도 횟수를 쓰지 않도록 이번 주기를 멈춘다`() {
        val first = delivery(member = 1)
        val second = delivery(member = 2)
        provider.sendResult = InboxPushSendResult.Retryable("CONNECT_FAILED")

        val attempted = recovery.processDue()

        assertThat(attempted).isEqualTo(1)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries.delivery(first).attemptCount).isEqualTo(1)
        assertThat(deliveries.delivery(second).attemptCount).isZero()
        assertThat(deliveries.delivery(second).status).isEqualTo(InboxPushDeliveryStatus.PENDING)
    }

    @Test
    fun `한 작업의 처리가 예외로 끝나도 다음 작업은 처리한다`() {
        val broken = delivery(member = 1)
        val healthy = delivery(member = 2)
        deliveries.brokenIds += broken

        val attempted = recovery.processDue()

        assertThat(attempted).isEqualTo(2)
        assertThat(provider.sentTokens).containsExactly("token-2")
        assertThat(deliveries.delivery(broken).status).isEqualTo(InboxPushDeliveryStatus.PENDING)
        assertThat(deliveries.delivery(healthy).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `준비 단계에서 계속 실패하는 작업이 한 주기 분량만큼 앞에 쌓여 있어도 뒤의 작업을 다음 주기에 처리한다`() {
        val broken = (1L..InboxPushPolicy.RECOVERY_BATCH_SIZE).map { delivery(member = it) }
        val healthy = delivery(member = 1_000)
        deliveries.brokenIds += broken

        // 첫 주기는 앞의 작업만으로 한 주기 분량을 다 쓴다.
        assertThat(recovery.processDue()).isEqualTo(InboxPushPolicy.RECOVERY_BATCH_SIZE)
        assertThat(provider.sendRequests).isEmpty()
        // 실패한 작업은 상태와 시도 횟수는 그대로 두고 다음 시도 시각만 미룬다.
        assertThat(broken.map { deliveries.delivery(it) }).allSatisfy { row ->
            assertThat(row.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
            assertThat(row.attemptCount).isZero()
            assertThat(row.nextAttemptAt).isEqualTo(now.plus(Duration.ofMinutes(1)))
        }

        // 다음 주기에는 실패한 작업들이 다시 대상이 되더라도 미뤄진 만큼 뒤로 가서, 기다리던 작업이 먼저 잡힌다.
        clock.now = now.plus(Duration.ofMinutes(1))
        recovery.processDue()

        assertThat(provider.sentTokens).containsExactly("token-1000")
        assertThat(deliveries.delivery(healthy).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `주기 한 번에 쓰는 시간을 넘기면 남은 작업은 다음 주기로 넘긴다`() {
        delivery(member = 1)
        val second = delivery(member = 2)
        provider.duringSend = { clock.now = clock.now.plus(InboxPushPolicy.RECOVERY_TIME_BUDGET) }

        val attempted = recovery.processDue()

        assertThat(attempted).isEqualTo(1)
        assertThat(deliveries.delivery(second).status).isEqualTo(InboxPushDeliveryStatus.PENDING)

        provider.duringSend = null
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sentTokens).containsExactly("token-1", "token-2")
    }

    private fun delivery(
        member: Long,
        firstAttemptAt: Instant = now,
    ): InboxPushDeliveryId {
        val memberId = MemberId(member)
        val notification = draft(occurredAt = now, dedupKey = "coffee-chat:request:$member:requested", pushRequested = true)
        tokens.register(memberId, "token-$member")
        notifications.record(memberId, notification)
        deliveries.createIfAbsent(listOf(memberId), notification.area, notification.dedupKey, validUntil, firstAttemptAt, now)
        return deliveries.deliveries().last().id
    }
}
