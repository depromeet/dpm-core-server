package core.application.notification.push.application.service

import core.application.support.FakeInboxPushDeliveryPersistencePort
import core.application.support.FakeInboxPushNotificationStore
import core.application.support.FakeInboxPushProvider
import core.application.support.FakeInboxPushSendGuard
import core.application.support.FakeNotificationTokenPort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.InboxPushTestSupport
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushSendGuard
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** 실제 행 잠금으로 정해지는 동시 선점과 트랜잭션 경계는 MySQL 통합 테스트에서 검증한다. */
class InboxPushDeliveryProcessorTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val validUntil = now.plus(Duration.ofHours(1))
    private val clock = MutableClock(now)
    private val notifications = FakeInboxPushNotificationStore()
    private val deliveries = FakeInboxPushDeliveryPersistencePort(notifications)
    private val tokens = FakeNotificationTokenPort()
    private val provider = FakeInboxPushProvider()
    private val member = MemberId(1)
    private val processor = processor()

    @Test
    fun `모든 기기가 접수되면 기기마다 티켓과 영수증 확인 시각을 남기고 작업을 끝낸다`() {
        tokens.register(member, "token-a")
        tokens.register(member, "token-b")
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("token-a", "token-b")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        assertThat(deliveries.devices()).allSatisfy { device ->
            assertThat(device.status).isEqualTo(InboxPushDeviceStatus.TICKETED)
            assertThat(device.ticketedAt).isEqualTo(now)
            assertThat(device.receiptCheckAfter).isEqualTo(now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY))
        }
        assertThat(device("token-a").ticketId).isEqualTo("ticket-token-a")
    }

    @Test
    fun `알림 문구와 이동에 필요한 식별 값, 유효 시간을 메시지에 담는다`() {
        tokens.register(member, "token-a")
        val id = delivery()

        processor.process(id)

        val message = provider.sendRequests.single().single()
        assertThat(message.title).isEqualTo("커피챗 신청이 도착했어요")
        assertThat(message.body).isEqualTo("신청 내용을 확인해 주세요")
        assertThat(message.expiresAt).isEqualTo(validUntil)
        assertThat(message.data).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                "type" to "COFFEE_CHAT_REQUEST_RECEIVED",
                "area" to "COFFEE_CHAT",
                "inboxNotificationId" to notifications.all().single().id.value,
                "targetType" to "COFFEE_CHAT_REQUEST",
                "targetId" to 1L,
            ),
        )
        assertThat(message.toString()).doesNotContain("token-a").doesNotContain("커피챗")
    }

    @Test
    fun `일부 기기만 실패하면 기기별로 결과를 나눠 남기고 속도 제한된 기기만 다시 보낸다`() {
        listOf("ok", "gone", "limited", "rejected").forEach { tokens.register(member, it) }
        provider.tickets["gone"] = InboxPushTicket.DeviceNotRegistered
        provider.tickets["limited"] = InboxPushTicket.Throttled("MessageRateExceeded")
        provider.tickets["rejected"] = InboxPushTicket.Rejected("MessageTooBig")
        val id = delivery()

        val first = processor.process(id)

        assertThat(first).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(device("ok").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("gone").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(device("limited").status).isEqualTo(InboxPushDeviceStatus.RETRY_WAITING)
        assertThat(device("limited").errorCode).isEqualTo("MessageRateExceeded")
        assertThat(device("rejected").status).isEqualTo(InboxPushDeviceStatus.REJECTED)
        assertThat(device("rejected").errorCode).isEqualTo("MessageTooBig")
        // 무효 토큰은 그 기기만 지운다.
        assertThat(tokens.tokensOf(member)).containsExactlyInAnyOrder("ok", "limited", "rejected")
        val waiting = deliveries.delivery(id)
        assertThat(waiting.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
        assertThat(waiting.nextAttemptAt).isEqualTo(now.plus(Duration.ofMinutes(1)))

        // 재시도 시각 전에는 선점되지 않는다.
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)

        provider.tickets.remove("limited")
        clock.now = now.plus(Duration.ofMinutes(1))
        val second = processor.process(id)

        assertThat(second).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests).hasSize(2)
        assertThat(provider.sendRequests[1].map { it.token }).containsExactly("limited")
        assertThat(device("limited").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("limited").attemptCount).isEqualTo(2)
        assertThat(device("ok").attemptCount).isEqualTo(1)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `공급자가 요청을 받지 않으면 간격을 늘려 가며 다시 보내고 횟수를 다 쓰면 그만둔다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        val id = delivery(validUntil = now.plus(Duration.ofDays(1)))

        val expectedDelays = listOf(1L, 2L, 4L, 8L).map(Duration::ofMinutes)
        expectedDelays.forEachIndexed { index, delay ->
            assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.PROVIDER_UNAVAILABLE)
            val waiting = deliveries.delivery(id)
            assertThat(waiting.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
            assertThat(waiting.attemptCount).isEqualTo(index + 1)
            assertThat(waiting.nextAttemptAt).isEqualTo(clock.now.plus(delay))
            assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.RETRY_WAITING)
            assertThat(device("token-a").errorCode).isEqualTo("HTTP_503")
            clock.now = waiting.nextAttemptAt
        }

        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.PROVIDER_UNAVAILABLE)

        assertThat(provider.sendRequests).hasSize(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.GAVE_UP)
        clock.now = clock.now.plus(Duration.ofDays(1))
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests).hasSize(InboxPushPolicy.MAX_ATTEMPTS)
    }

    @Test
    fun `다음 재시도가 유효 시간을 넘기면 재시도하지 않고 끝낸다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("CONNECT_FAILED")
        val id = delivery(validUntil = now.plus(Duration.ofSeconds(60)))

        processor.process(id)

        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.EXPIRED)
    }

    @Test
    fun `응답을 받지 못해 접수 여부를 모르면 접수 불명으로 남기고 다시 보내지 않는다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Uncertain("RESPONSE_LOST")
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").errorCode).isEqualTo("RESPONSE_LOST")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)

        provider.sendResult = null
        clock.now = now.plus(Duration.ofMinutes(30))
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `공급자가 요청 자체를 거부하면 다시 보내지 않는다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Rejected("HTTP_400")
        val id = delivery()

        processor.process(id)

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.REJECTED)
        assertThat(device("token-a").errorCode).isEqualTo("HTTP_400")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `티켓 수가 보낸 메시지 수와 다르면 어느 기기가 접수됐는지 알 수 없어 모두 접수 불명으로 둔다`() {
        tokens.register(member, "token-a")
        tokens.register(member, "token-b")
        provider.sendResult = InboxPushSendResult.Responded(listOf(InboxPushTicket.Accepted("only-one")))
        val id = delivery()

        processor.process(id)

        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(deliveries.devices().map { it.ticketId }).containsOnlyNulls()
    }

    @Test
    fun `공급자 호출이 예외로 끝나도 요청이 나갔을 수 있으므로 접수 불명으로 둔다`() {
        tokens.register(member, "token-a")
        provider.duringSend = { error("token-a 가 들어 있는 예외 메시지") }
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").errorCode).isEqualTo("CLIENT_FAILURE")
    }

    @Test
    fun `티켓 ID 없이 접수되면 접수로 남기되 영수증 확인 대상에는 넣지 않는다`() {
        tokens.register(member, "token-a")
        provider.tickets["token-a"] = InboxPushTicket.Accepted(null)
        val id = delivery()

        processor.process(id)

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("token-a").receiptCheckAfter).isNull()
    }

    @Test
    fun `유효 시간이 지난 작업은 보내지 않고 끝낸다`() {
        tokens.register(member, "token-a")
        val id = delivery(validUntil = now.plus(Duration.ofMinutes(10)))
        clock.now = now.plus(Duration.ofMinutes(10))

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
        assertThat(deliveries.devices()).isEmpty()
    }

    @Test
    fun `발송 직전 재검사에서 원본이 유효하지 않으면 보내지 않고 끝낸다`() {
        tokens.register(member, "token-a")
        val guard = FakeInboxPushSendGuard(InboxNotificationArea.COFFEE_CHAT, sendable = false)
        val guarded = processor(listOf(guard))
        val id = delivery()

        val result = guarded.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.CANCELLED)
        assertThat(guard.calls.single().first).isEqualTo(member)
        assertThat(guard.calls.single().second.id).isEqualTo(1L)
    }

    @Test
    fun `재검사 구현이 없는 영역의 알림은 그대로 보낸다`() {
        tokens.register(member, "token-a")
        val gatheringGuard = FakeInboxPushSendGuard(InboxNotificationArea.GATHERING, sendable = false)
        val guarded = processor(listOf(gatheringGuard))
        val id = delivery()

        assertThat(guarded.process(id)).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(gatheringGuard.calls).isEmpty()
        assertThat(provider.sentTokens).containsExactly("token-a")
    }

    @Test
    fun `한 영역에 재검사 구현을 둘 등록하면 조립에 실패한다`() {
        val guards =
            listOf(
                FakeInboxPushSendGuard(InboxNotificationArea.COFFEE_CHAT),
                FakeInboxPushSendGuard(InboxNotificationArea.COFFEE_CHAT),
            )

        assertThatThrownBy { processor(guards) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `등록된 기기가 없으면 보내지 않고 작업을 끝낸다`() {
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `다른 회원에게도 등록된 기기와 다른 회원의 기기에는 보내지 않는다`() {
        tokens.register(member, "mine")
        tokens.register(member, "shared")
        tokens.register(MemberId(2), "shared")
        tokens.register(MemberId(2), "others")
        val id = delivery()

        processor.process(id)

        assertThat(provider.sentTokens).containsExactly("mine")
        assertThat(deliveries.devices().map { it.tokenHash }).containsExactly(InboxPushDeviceToken.hash("mine"))
    }

    @Test
    fun `기록 뒤 발송 전에 기기 주인이 바뀌면 그 기기에는 보내지 않는다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        // 같은 기기로 다른 회원이 로그인하면 이전 회원의 토큰 행이 지워진다.
        tokens.deleteByTokenExceptMember("token-a", MemberId(2))
        tokens.register(MemberId(2), "token-a")

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
    }

    @Test
    fun `다른 실행자가 선점해 처리 중인 작업은 선점하지 못한다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        var concurrent: InboxPushProcessResult? = null
        provider.duringSend = {
            provider.duringSend = null
            concurrent = processor.process(id)
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(concurrent).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `전송 뒤 결과를 기록하지 못하면 선점이 만료된 뒤 접수 불명으로 정리하고 다시 보내지 않는다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        deliveries.recordFailures = 3

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.RECORD_FAILED)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.SENDING)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.PROCESSING)

        // 선점이 살아 있는 동안에는 이어받지 못한다.
        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE).minusMillis(1)
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
        val recovered = processor.process(id)

        assertThat(recovered).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").errorCode).isEqualTo("INTERRUPTED")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `결과 기록이 일시적으로 실패하면 다시 시도해 남긴다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        deliveries.recordFailures = 2

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
    }

    @Test
    fun `선점이 만료돼 다른 실행자가 이어받았으면 늦게 도착한 결과를 쓰지 않는다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        var takeover: InboxPushProcessResult? = null
        provider.duringSend = {
            provider.duringSend = null
            clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
            takeover = processor.process(id)
        }

        val result = processor.process(id)

        assertThat(takeover).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").ticketId).isNull()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `접수된 기기가 로그아웃 후 다시 로그인해 토큰 행이 새로 생겨도 재시도 때 다시 보내지 않는다`() {
        tokens.register(member, "token-a")
        tokens.register(member, "token-b")
        provider.tickets["token-b"] = InboxPushTicket.Throttled("MessageRateExceeded")
        val id = delivery()
        processor.process(id)
        tokens.deleteByMemberIdAndToken(member, "token-a")
        tokens.register(member, "token-a")
        tokens.register(member, "token-c")
        provider.tickets.clear()
        clock.now = now.plus(Duration.ofMinutes(1))

        processor.process(id)

        // 이미 접수된 token-a 는 빠지고, 재시도 대상 token-b 와 그 사이 새로 등록된 token-c 만 나간다.
        assertThat(provider.sendRequests[1].map { it.token }).containsExactlyInAnyOrder("token-b", "token-c")
        assertThat(deliveries.devices()).hasSize(3)
    }

    @Test
    fun `재시도를 기다리는 동안 토큰이 지워진 기기는 보내지 않고 취소로 남긴다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_429")
        val id = delivery()
        processor.process(id)
        tokens.deleteByMemberId(member)
        provider.sendResult = null
        clock.now = now.plus(Duration.ofMinutes(1))

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.CANCELLED)
        assertThat(device("token-a").errorCode).isEqualTo("TOKEN_REMOVED")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `기기가 요청 한도보다 많으면 요청을 나눠 보내고 요청마다 결과를 따로 남긴다`() {
        val all = (1..InboxPushPolicy.SEND_BATCH_SIZE + 1).map { "token-%03d".format(it) }
        all.forEach { tokens.register(member, it) }
        val id = delivery()

        processor.process(id)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(deliveries.devices()).hasSize(all.size)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
    }

    @Test
    fun `없는 작업은 선점하지 못한다`() {
        assertThat(processor.process(InboxPushDeliveryId(999))).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
    }

    private fun processor(guards: List<InboxPushSendGuard> = emptyList()) =
        InboxPushDeliveryProcessor(
            inboxPushDeliveryPersistencePort = deliveries,
            notificationPersistencePort = tokens,
            inboxPushProviderPort = provider,
            guards = guards,
            transactionTemplate = InboxPushTestSupport.transactionTemplate(),
            clock = clock,
        )

    private fun delivery(validUntil: Instant = this.validUntil): InboxPushDeliveryId {
        val notification =
            draft(
                type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
                occurredAt = now,
                dedupKey = "coffee-chat:request:1:requested",
                pushRequested = true,
            )
        notifications.record(member, notification)
        deliveries.createIfAbsent(listOf(member), notification.area, notification.dedupKey, validUntil, now, now)
        return deliveries.deliveries().single().id
    }

    private fun device(token: String) = deliveries.device(InboxPushDeviceToken.hash(token))
}
