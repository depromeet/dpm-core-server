package core.application.notification.push.application.service

import core.application.support.FakeInboxPushDeliveryPersistencePort
import core.application.support.FakeInboxPushNotificationStore
import core.application.support.FakeInboxPushProvider
import core.application.support.FakeNotificationTokenPort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.InboxPushTestSupport
import core.application.support.MutableClock
import core.domain.member.vo.MemberId
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import java.time.Duration
import java.time.Instant

class InboxPushReceiptCheckerTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val firstCheckAt = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
    private val clock = MutableClock(now)
    private val notifications = FakeInboxPushNotificationStore()
    private val deliveries = FakeInboxPushDeliveryPersistencePort(notifications)
    private val tokens = FakeNotificationTokenPort()
    private val provider = FakeInboxPushProvider()
    private val member = MemberId(1)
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
    private val checkerTransactions = InboxPushTestSupport.transactionManager()
    private val checker =
        InboxPushReceiptChecker(
            inboxPushDeliveryPersistencePort = deliveries,
            notificationPersistencePort = tokens,
            inboxPushProviderPort = provider,
            transactionTemplate = InboxPushTestSupport.transactionTemplate(checkerTransactions),
            clock = clock,
        )

    /** 기기 두 대가 모두 접수(TICKETED)된 상태에서 시작한다. */
    @BeforeEach
    fun ticketed() {
        tokens.register(member, "token-a")
        tokens.register(member, "token-b")
        val notification = draft(occurredAt = now, dedupKey = "coffee-chat:request:1:requested", pushRequested = true)
        notifications.record(member, notification)
        deliveries.createIfAbsent(listOf(member), notification.area, notification.dedupKey, now.plusSeconds(3600), now, now)
        processor.process(deliveries.deliveries().single().id)
    }

    @Test
    fun `접수 직후에는 영수증을 조회하지 않고 첫 확인 시각이 되면 한 요청으로 조회한다`() {
        clock.now = firstCheckAt.minusMillis(1)
        assertThat(checker.checkDue()).isZero()
        assertThat(provider.receiptRequests).isEmpty()

        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.Accepted
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted

        assertThat(checker.checkDue()).isEqualTo(2)
        assertThat(provider.receiptRequests.single()).containsExactlyInAnyOrder("ticket-token-a", "ticket-token-b")
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.PROVIDER_ACCEPTED)
        // 영수증으로 푸시를 다시 보내지 않는다.
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(checker.checkDue()).isZero()
    }

    @Test
    fun `영수증이 등록되지 않은 기기라고 답하면 그 기기의 토큰만 지운다`() {
        tokens.register(MemberId(2), "token-other")
        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.DeviceNotRegistered
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted

        checker.checkDue()

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(device("token-b").status).isEqualTo(InboxPushDeviceStatus.PROVIDER_ACCEPTED)
        assertThat(tokens.tokensOf(member)).containsExactly("token-b")
        assertThat(tokens.tokensOf(MemberId(2))).containsExactly("token-other")
    }

    @Test
    fun `영수증이 실패면 오류 코드와 함께 남기고 다시 보내지 않는다`() {
        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.Failed("MessageRateExceeded")
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted

        checker.checkDue()

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.PROVIDER_REJECTED)
        assertThat(device("token-a").errorCode).isEqualTo("MessageRateExceeded")
        assertThat(tokens.tokensOf(member)).containsExactly("token-a", "token-b")
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `영수증이 아직 없으면 접수 상태로 두고 다음 확인 시각에 다시 조회한다`() {
        clock.now = firstCheckAt
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted

        checker.checkDue()

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("token-a").receiptCheckAfter).isEqualTo(firstCheckAt.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL))
        assertThat(device("token-a").receiptAttemptCount).isEqualTo(1)
        assertThat(checker.checkDue()).isZero()

        clock.now = firstCheckAt.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        provider.receipts["ticket-token-a"] = InboxPushReceipt.Accepted

        assertThat(checker.checkDue()).isEqualTo(1)
        assertThat(provider.receiptRequests.last()).containsExactly("ticket-token-a")
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.PROVIDER_ACCEPTED)
    }

    @Test
    fun `영수증 조회가 실패하면 상태를 바꾸지 않고 다음 확인 시각에 다시 조회한다`() {
        clock.now = firstCheckAt
        provider.receiptResult = InboxPushReceiptResult.Failed("HTTP_503")

        assertThat(checker.checkDue()).isEqualTo(2)

        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        provider.receiptResult = null
        provider.receipts["ticket-token-a"] = InboxPushReceipt.Accepted
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted
        clock.now = firstCheckAt.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        checker.checkDue()
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.PROVIDER_ACCEPTED)
    }

    @Test
    fun `보관 기간이 지나도록 영수증이 없으면 확인을 그만둔다`() {
        clock.now = now.plus(InboxPushPolicy.RECEIPT_RETENTION).minus(Duration.ofMinutes(1))
        checker.checkDue()
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)

        clock.now = now.plus(InboxPushPolicy.RECEIPT_RETENTION).plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        checker.checkDue()

        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.RECEIPT_MISSING)
        assertThat(checker.checkDue()).isZero()
    }

    @Test
    fun `접수 뒤 로그아웃한 기기는 영수증이 무효여도 지울 토큰이 없어 상태만 남긴다`() {
        tokens.deleteByMemberIdAndToken(member, "token-a")
        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.DeviceNotRegistered

        checker.checkDue()

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(tokens.tokensOf(member)).containsExactly("token-b")
    }

    @Test
    fun `접수 뒤 같은 토큰을 지웠다가 다시 등록했으면 영수증이 무효여도 새 등록은 지우지 않는다`() {
        val sentWith = device("token-a").tokenRegistrationId
        tokens.deleteByMemberIdAndToken(member, "token-a")
        val registeredAgain = tokens.register(member, "token-a")
        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.DeviceNotRegistered

        checker.checkDue()

        assertThat(registeredAgain).isNotEqualTo(sentWith)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(tokens.tokensOf(member)).containsExactlyInAnyOrder("token-a", "token-b")
    }

    @Test
    fun `영수증 결과는 기기별 행마다 따로 커밋해 한 행의 기록이 실패해도 나머지는 남긴다`() {
        clock.now = firstCheckAt
        provider.receipts["ticket-token-a"] = InboxPushReceipt.Accepted
        provider.receipts["ticket-token-b"] = InboxPushReceipt.Accepted
        deliveries.receiptCloseFailures = 1

        assertThat(checker.checkDue()).isEqualTo(2)

        // 확인할 행을 잡는 트랜잭션 하나와 기기별 행마다 하나씩.
        verify(checkerTransactions, times(3)).getTransaction(any())
        assertThat(deliveries.devices().map { it.status })
            .containsExactlyInAnyOrder(InboxPushDeviceStatus.TICKETED, InboxPushDeviceStatus.PROVIDER_ACCEPTED)

        // 기록하지 못한 행은 미뤄 둔 다음 확인 시각에 다시 확인한다.
        clock.now = firstCheckAt.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        assertThat(checker.checkDue()).isEqualTo(1)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.PROVIDER_ACCEPTED)
    }

    private fun device(token: String) = deliveries.device(InboxPushDeviceToken.hash(token))
}
