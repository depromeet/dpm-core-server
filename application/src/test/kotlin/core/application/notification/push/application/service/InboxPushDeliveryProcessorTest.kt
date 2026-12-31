package core.application.notification.push.application.service

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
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
import core.domain.notification.inbox.vo.InboxNotificationTarget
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
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.slf4j.LoggerFactory
import org.springframework.transaction.TransactionDefinition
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
    private val withdrawn = mutableSetOf<Long>()
    private val transactions = InboxPushTestSupport.transactionManager()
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
    fun `티켓 ID 없이 접수됐다고 답하면 확인할 길이 없어 접수 불명으로 남기고 다시 보내지 않는다`() {
        tokens.register(member, "token-a")
        provider.tickets["token-a"] = InboxPushTicket.Accepted(null)
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").errorCode).isEqualTo("TICKET_ID_MISSING")
        assertThat(device("token-a").receiptCheckAfter).isNull()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        clock.now = now.plus(Duration.ofMinutes(30))
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `탈퇴하거나 삭제된 수신자에게는 토큰이 남아 있어도 보내지 않고 취소로 끝낸다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        withdrawn += member.value

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.CANCELLED)
        assertThat(deliveries.devices()).isEmpty()
        assertThat(tokens.tokensOf(member)).containsExactly("token-a")
    }

    @Test
    fun `재시도를 기다리는 동안 수신자가 탈퇴하면 다시 보내지 않고 기기별 행에 이유를 남긴다`() {
        tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        val id = delivery()
        processor.process(id)
        provider.sendResult = null
        withdrawn += member.value
        clock.now = now.plus(Duration.ofMinutes(1))

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.CANCELLED)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.CANCELLED)
        assertThat(device("token-a").errorCode).isEqualTo("RECIPIENT_WITHDRAWN")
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
        val all = registerOverOneBatch()
        val id = delivery()
        // 둘째 요청을 보내는 시점에 첫 묶음의 결과는 이미 기록돼 있고, 둘째 묶음의 기기만 요청 중이다.
        val statusesAtSecondRequest = mutableListOf<InboxPushDeviceStatus>()
        provider.duringSend = {
            if (provider.sendRequests.size == 2) statusesAtSecondRequest += deliveries.devices().map { it.status }
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(statusesAtSecondRequest.count { it == InboxPushDeviceStatus.TICKETED })
            .isEqualTo(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(statusesAtSecondRequest.count { it == InboxPushDeviceStatus.SENDING }).isEqualTo(1)
        assertThat(deliveries.devices()).hasSize(all.size)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `기기가 한 묶음 이하면 선점·준비와 기록·마무리 두 번의 트랜잭션으로 끝낸다`() {
        (1..InboxPushPolicy.SEND_BATCH_SIZE).forEach { tokens.register(member, "token-%03d".format(it)) }
        val id = delivery()

        processor.process(id)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        verify(transactions, times(2)).getTransaction(any())
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 둘째 묶음 기기의 주인이 바뀌면 그 기기에는 보내지 않는다`() {
        registerOverOneBatch()
        val id = delivery()
        var later: String? = null
        provider.duringSend = {
            provider.duringSend = null
            // 첫 요청에 들지 않은 기기로 다른 회원이 로그인한다.
            later = tokens.tokensOf(member).single { it !in provider.sentTokens }
            tokens.deleteByTokenExceptMember(later!!, MemberId(2))
            tokens.register(MemberId(2), later!!)
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(provider.sentTokens).doesNotContain(later)
        assertThat(deliveries.devices().map { it.tokenHash }).doesNotContain(InboxPushDeviceToken.hash(later!!))
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 유효 시간이 지나면 둘째 묶음은 보내지 않고 만료로 끝낸다`() {
        registerOverOneBatch()
        val id = delivery()
        provider.duringSend = { clock.now = validUntil }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        // 첫 묶음의 결과는 남고, 보내지 않은 기기는 행이 없다.
        assertThat(deliveries.devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 수신자가 탈퇴하면 둘째 묶음은 보내지 않는다`() {
        registerOverOneBatch()
        val id = delivery()
        provider.duringSend = { withdrawn += member.value }

        processor.process(id)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.CANCELLED)
    }

    @Test
    fun `첫 묶음을 기록한 뒤 선점을 잃으면 둘째 묶음은 보내지 않고 이어받은 실행자가 남은 기기에만 보낸다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        var takeover: InboxPushProcessResult? = null
        // 첫 묶음의 결과를 기록한 뒤 다음 묶음을 준비하기 직전에 선점이 만료돼 넘어간다.
        deliveries.beforeRenewClaim = {
            deliveries.beforeRenewClaim = null
            clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
            takeover = processor.process(id)
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(takeover).isEqualTo(InboxPushProcessResult.SENT)
        // 먼저 선점한 쪽은 첫 묶음만, 이어받은 쪽은 남은 한 대만 보냈다. 같은 기기에 두 번 나가지 않는다.
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 선점을 잃으면 그 결과를 쓰지 않고 둘째 묶음도 보내지 않는다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        var takeover: InboxPushProcessResult? = null
        provider.duringSend = {
            provider.duringSend = null
            clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
            takeover = processor.process(id)
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(takeover).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        // 요청이 나갔을 수 있는 첫 묶음만 접수 불명이고, 이어받은 쪽이 보낸 한 대는 접수로 남는다.
        assertThat(deliveries.devices().count { it.status == InboxPushDeviceStatus.UNCERTAIN })
            .isEqualTo(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices().count { it.status == InboxPushDeviceStatus.TICKETED }).isEqualTo(1)
    }

    @Test
    fun `첫 묶음을 보내다 서버가 중단되면 복구가 그 묶음만 접수 불명으로 두고 아직 요청하지 않은 기기에 보낸다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        provider.duringSend = {
            provider.duringSend = null
            throw ProcessKilled()
        }

        assertThatThrownBy { processor.process(id) }.isInstanceOf(ProcessKilled::class.java)

        // 요청 중이던 첫 묶음만 SENDING 이고, 둘째 묶음의 기기는 행이 없다.
        assertThat(deliveries.devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.SENDING)

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
        val recovered = processor.process(id)

        assertThat(recovered).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(deliveries.devices().count { it.status == InboxPushDeviceStatus.UNCERTAIN })
            .isEqualTo(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices().count { it.status == InboxPushDeviceStatus.TICKETED }).isEqualTo(1)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `한 번의 처리 안에서는 재시도 대기가 된 기기에 다시 요청하지 않고 다음 시도로 넘긴다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        var throttled: String? = null
        provider.duringSend = {
            provider.duringSend = null
            throttled = provider.sentTokens.first()
            provider.tickets[throttled!!] = InboxPushTicket.Throttled("MessageRateExceeded")
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(device(throttled!!).status).isEqualTo(InboxPushDeviceStatus.RETRY_WAITING)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.PENDING)

        provider.tickets.clear()
        clock.now = now.plus(Duration.ofMinutes(1))
        processor.process(id)

        assertThat(provider.sendRequests.last().map { it.token }).containsExactly(throttled)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `첫 묶음의 요청 전체가 실패하면 남은 묶음은 보내지 않고 다음 시도에서 모두 다시 보낸다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.PROVIDER_UNAVAILABLE)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries.devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.RETRY_WAITING)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.PENDING)

        provider.sendResult = null
        provider.sendRequests.clear()
        clock.now = now.plus(Duration.ofMinutes(1))
        processor.process(id)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
    }

    @Test
    fun `둘째 묶음을 준비하다 예외가 나면 선점을 풀어 다음 시도가 남은 기기부터 이어서 보내게 한다`() {
        val all = registerOverOneBatch()
        var checks = 0
        val failingOnce =
            object : InboxPushSendGuard {
                override val area = InboxNotificationArea.COFFEE_CHAT

                override fun canSend(
                    recipientId: MemberId,
                    type: String,
                    target: InboxNotificationTarget,
                ): Boolean {
                    if (++checks == 2) error("원본 조회 실패를 흉내 냅니다")
                    return true
                }
            }
        val guarded = processor(listOf(failingOnce))
        val id = delivery()

        val result = guarded.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.PREPARE_FAILED)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        // 첫 묶음의 결과는 남아 있고 요청 중으로 남은 기기는 없다.
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        val waiting = deliveries.delivery(id)
        assertThat(waiting.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
        assertThat(waiting.nextAttemptAt).isEqualTo(now.plus(Duration.ofMinutes(1)))

        clock.now = waiting.nextAttemptAt
        guarded.process(id)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `선점하다 예외가 나면 밖으로 던지지 않고 그 작업의 다음 시도 시각만 미룬다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        deliveries.brokenIds += id

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.PREPARE_FAILED)
        assertThat(provider.sendRequests).isEmpty()
        val postponed = deliveries.delivery(id)
        assertThat(postponed.status).isEqualTo(InboxPushDeliveryStatus.PENDING)
        assertThat(postponed.attemptCount).isZero()
        assertThat(postponed.nextAttemptAt).isEqualTo(now.plus(Duration.ofMinutes(1)))

        // 원인이 사라지면 미뤄 둔 시각에 평소대로 보낸다.
        deliveries.brokenIds.clear()
        clock.now = postponed.nextAttemptAt
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sentTokens).containsExactly("token-a")
    }

    @Test
    fun `기기별 행에는 요청할 때의 토큰 등록을 남기고 다시 보낼 때는 그때의 등록으로 바꾼다`() {
        val first = tokens.register(member, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        val id = delivery()
        processor.process(id)
        assertThat(device("token-a").tokenRegistrationId).isEqualTo(first)

        tokens.deleteByMemberIdAndToken(member, "token-a")
        val second = tokens.register(member, "token-a")
        provider.sendResult = null
        clock.now = now.plus(Duration.ofMinutes(1))
        processor.process(id)

        assertThat(second).isNotEqualTo(first)
        assertThat(device("token-a").tokenRegistrationId).isEqualTo(second)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
    }

    @Test
    fun `요청을 보낸 뒤 같은 토큰을 지웠다가 다시 등록했으면 무효 응답이 와도 새 등록은 지우지 않는다`() {
        tokens.register(member, "token-a")
        provider.tickets["token-a"] = InboxPushTicket.DeviceNotRegistered
        provider.duringSend = {
            tokens.deleteByMemberIdAndToken(member, "token-a")
            tokens.register(member, "token-a")
        }
        val id = delivery()

        processor.process(id)

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(tokens.tokensOf(member)).containsExactly("token-a")
    }

    @Test
    fun `준비 트랜잭션은 그 시점에 커밋된 내용을 읽도록 READ COMMITTED 로 열고 기록 트랜잭션은 기본 격리 수준으로 연다`() {
        registerOverOneBatch()
        val id = delivery()

        processor.process(id)

        val definitions = ArgumentCaptor.forClass(TransactionDefinition::class.java)
        verify(transactions, times(4)).getTransaction(definitions.capture())
        // 첫 묶음 선점·준비, 첫 묶음 기록, 둘째 묶음 준비, 둘째 묶음 기록·마무리 순이다.
        assertThat(definitions.allValues.map { it.isolationLevel }).containsExactly(
            TransactionDefinition.ISOLATION_READ_COMMITTED,
            TransactionDefinition.ISOLATION_DEFAULT,
            TransactionDefinition.ISOLATION_READ_COMMITTED,
            TransactionDefinition.ISOLATION_DEFAULT,
        )
    }

    @Test
    fun `첫 묶음을 보내는 동안 선점 기한이 지났어도 아무도 이어받지 않았으면 기한을 다시 잡고 둘째 묶음을 보낸다`() {
        val all = registerOverOneBatch()
        val id = delivery()
        val resumedAt = now.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
        var leaseAtSecondRequest: Instant? = null
        var takeoverDuringSecondRequest: InboxPushProcessResult? = null
        provider.duringSend = {
            if (provider.sendRequests.size == 1) {
                clock.now = resumedAt
            } else {
                provider.duringSend = null
                leaseAtSecondRequest = deliveries.delivery(id).nextAttemptAt
                // 기한을 다시 잡았으므로 둘째 묶음을 보내는 동안 다른 실행자가 이어받지 못한다.
                takeoverDuringSecondRequest = processor.process(id)
            }
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(leaseAtSecondRequest).isEqualTo(resumedAt.plus(InboxPushPolicy.CLAIM_LEASE))
        assertThat(takeoverDuringSecondRequest).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(deliveries.devices().map { it.status }).containsOnly(InboxPushDeviceStatus.TICKETED)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `뒤 묶음 준비가 되풀이해 실패해도 한 기기에 요청하는 횟수는 상한을 넘지 않고 상한에 이른 기기는 그만둔다`() {
        val all = registerOverOneBatch()
        // 요청마다 모든 기기가 속도 제한으로 거절돼 재시도 대기로 남는다.
        all.forEach { provider.tickets[it] = InboxPushTicket.Throttled("MessageRateExceeded") }
        val guard = FakeInboxPushSendGuard(InboxNotificationArea.COFFEE_CHAT)
        val guarded = processor(listOf(guard))
        val id = delivery()
        // 첫 묶음을 보낸 뒤 둘째 묶음을 준비할 때마다 재검사가 예외로 끝난다. 선점을 풀 때는 작업의 시도 횟수를 따지지 않는다.
        provider.duringSend = { guard.failure = IllegalStateException("원본 조회 실패를 흉내 냅니다") }
        repeat(InboxPushPolicy.MAX_ATTEMPTS) {
            guard.failure = null
            assertThat(guarded.process(id)).isEqualTo(InboxPushProcessResult.PREPARE_FAILED)
            clock.now = deliveries.delivery(id).nextAttemptAt
        }
        assertThat(provider.sendRequests.map { it.size })
            .containsOnly(InboxPushPolicy.SEND_BATCH_SIZE)
            .hasSize(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(deliveries.delivery(id).attemptCount).isEqualTo(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.PENDING)

        guard.failure = null
        guarded.process(id)

        // 상한까지 요청한 첫 묶음의 기기에는 더 보내지 않고, 아직 요청하지 않은 한 대에만 보낸다.
        assertThat(provider.sendRequests.last()).hasSize(1)
        val requestsPerToken = provider.sentTokens.groupingBy { it }.eachCount()
        assertThat(requestsPerToken.values.max()).isEqualTo(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(requestsPerToken.keys).containsExactlyInAnyOrderElementsOf(all)
        val exhausted = deliveries.devices().filter { it.attemptCount == InboxPushPolicy.MAX_ATTEMPTS }
        assertThat(exhausted).hasSize(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(deliveries.devices()).allSatisfy { device ->
            assertThat(device.status).isEqualTo(InboxPushDeviceStatus.GAVE_UP)
            assertThat(device.errorCode).isEqualTo("RETRY_EXHAUSTED")
            assertThat(device.attemptCount).isLessThanOrEqualTo(InboxPushPolicy.MAX_ATTEMPTS)
        }
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `상한까지 요청한 기기만 그만두고 같은 작업의 다른 기기에는 계속 보낸다`() {
        val all = registerOverOneBatch()
        val firstBatch = all.sortedBy { InboxPushDeviceToken.hash(it) }.take(InboxPushPolicy.SEND_BATCH_SIZE)
        val last = (all - firstBatch.toSet()).single()
        firstBatch.forEach { provider.tickets[it] = InboxPushTicket.Throttled("MessageRateExceeded") }
        val guard = FakeInboxPushSendGuard(InboxNotificationArea.COFFEE_CHAT)
        val guarded = processor(listOf(guard))
        val id = delivery()
        provider.duringSend = { guard.failure = IllegalStateException("원본 조회 실패를 흉내 냅니다") }
        repeat(InboxPushPolicy.MAX_ATTEMPTS) {
            guard.failure = null
            guarded.process(id)
            clock.now = deliveries.delivery(id).nextAttemptAt
        }

        guard.failure = null
        val result = guarded.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.last().map { it.token }).containsExactly(last)
        assertThat(device(last).status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(firstBatch.map { device(it).status }).containsOnly(InboxPushDeviceStatus.GAVE_UP)
        assertThat(firstBatch.map { device(it).errorCode }).containsOnly("RETRY_EXHAUSTED")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
    }

    @Test
    fun `공급자가 알 수 없는 상태로 답한 기기는 접수 불명으로 남기고 다시 보내지도 토큰을 지우지도 않는다`() {
        tokens.register(member, "token-a")
        tokens.register(member, "token-b")
        provider.tickets["token-a"] = InboxPushTicket.Unrecognized
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-a").errorCode).isEqualTo("TICKET_STATUS_UNKNOWN")
        assertThat(device("token-a").ticketId).isNull()
        assertThat(device("token-b").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(tokens.tokensOf(member)).containsExactlyInAnyOrder("token-a", "token-b")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)

        clock.now = now.plus(Duration.ofHours(1)).minusSeconds(1)
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `한 응답에서 같은 티켓 ID 가 여러 기기에 붙어 오면 그 기기들은 접수로 남기지 않고 접수 불명으로 둔다`() {
        listOf("token-a", "token-b", "token-c").forEach { tokens.register(member, it) }
        provider.tickets["token-a"] = InboxPushTicket.Accepted("ticket-same")
        provider.tickets["token-b"] = InboxPushTicket.Accepted("ticket-same")
        val id = delivery()

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        listOf("token-a", "token-b").forEach { token ->
            assertThat(device(token).status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
            assertThat(device(token).errorCode).isEqualTo("TICKET_ID_DUPLICATED")
            assertThat(device(token).ticketId).isNull()
            assertThat(device(token).receiptCheckAfter).isNull()
        }
        // ID 가 겹치지 않은 기기는 평소대로 접수로 남긴다.
        assertThat(device("token-c").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("token-c").ticketId).isEqualTo("ticket-token-c")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `저장 한도를 넘는 티켓 ID 는 그 기기만 접수 불명으로 남기고 원문을 로그에 쓰지 않는다`() {
        val atLimit = "B".repeat(InboxPushPolicy.MAX_TICKET_ID_LENGTH)
        val overLimit = "C".repeat(InboxPushPolicy.MAX_TICKET_ID_LENGTH + 1)
        listOf("token-a", "token-b", "token-c").forEach { tokens.register(member, it) }
        provider.tickets["token-b"] = InboxPushTicket.Accepted(atLimit)
        provider.tickets["token-c"] = InboxPushTicket.Accepted(overLimit)
        val id = delivery()

        val logs = capturingLogs { assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.SENT) }

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("token-b").status).isEqualTo(InboxPushDeviceStatus.TICKETED)
        assertThat(device("token-b").ticketId).isEqualTo(atLimit)
        assertThat(device("token-c").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(device("token-c").errorCode).isEqualTo("TICKET_ID_TOO_LONG")
        assertThat(device("token-c").ticketId).isNull()
        assertThat(device("token-c").receiptCheckAfter).isNull()
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.COMPLETED)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(logs).isNotEmpty().allSatisfy { event ->
            assertThat(event.formattedMessage).doesNotContain("CCCC").doesNotContain("token-c")
            assertThat(event.throwableProxy).isNull()
        }
    }

    @Test
    fun `준비를 마친 뒤 보내기 직전에 유효 시간이 끝나면 보내지 않고 만료로 닫으며 일시 실패는 다시 시도한다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        deliveries.afterMarkSending = { clock.now = validUntil }
        deliveries.recordFailures = 2

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.EXPIRED)
        assertThat(device("token-a").errorCode).isEqualTo("VALID_UNTIL_PASSED")
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
    }

    @Test
    fun `보내기 직전에 만료된 묶음을 끝내 닫지 못해도 보내지는 않는다`() {
        tokens.register(member, "token-a")
        val id = delivery()
        deliveries.afterMarkSending = { clock.now = validUntil }
        deliveries.recordFailures = 3

        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.RECORD_FAILED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.SENDING)

        // 다음 선점에서는 요청이 나갔는지 구분할 수 없어 접수 불명으로 정리하고, 유효 시간이 지났으므로 보내지 않는다.
        deliveries.afterMarkSending = null
        clock.now = clock.now.plus(InboxPushPolicy.CLAIM_LEASE)
        processor.process(id)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
    }

    @Test
    fun `둘째 묶음을 보내기 직전에 유효 시간이 끝나면 재시도 대기 기기까지 만료로 닫고 접수됐거나 접수 불명인 기기는 남긴다`() {
        // 묶음은 토큰 해시 순서로 나뉜다. 앞의 두 기기는 첫 묶음에, 마지막 기기는 둘째 묶음에 들어간다.
        val inOrder = registerOverOneBatch().sortedBy { InboxPushDeviceToken.hash(it) }
        val (throttled, unknown) = inOrder
        provider.tickets[throttled] = InboxPushTicket.Throttled("MessageRateExceeded")
        provider.tickets[unknown] = InboxPushTicket.Unrecognized
        val id = delivery()
        var prepared = 0
        deliveries.afterMarkSending = { if (++prepared == 2) clock.now = validUntil }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(device(throttled).status).isEqualTo(InboxPushDeviceStatus.EXPIRED)
        assertThat(device(inOrder.last()).status).isEqualTo(InboxPushDeviceStatus.EXPIRED)
        assertThat(device(unknown).status).isEqualTo(InboxPushDeviceStatus.UNCERTAIN)
        assertThat(deliveries.devices().count { it.status == InboxPushDeviceStatus.TICKETED })
            .isEqualTo(InboxPushPolicy.SEND_BATCH_SIZE - 2)
        assertThat(deliveries.delivery(id).status).isEqualTo(InboxPushDeliveryStatus.EXPIRED)
    }

    @Test
    fun `무효 응답이 온 기기는 요청할 때의 등록 행만 지우고 같은 회원의 다른 기기와 다른 회원의 등록은 남긴다`() {
        tokens.register(member, "token-a")
        val kept = tokens.register(member, "token-b")
        val others = tokens.register(MemberId(2), "token-c")
        provider.tickets["token-a"] = InboxPushTicket.DeviceNotRegistered
        val id = delivery()

        processor.process(id)

        assertThat(device("token-a").status).isEqualTo(InboxPushDeviceStatus.TOKEN_INVALID)
        assertThat(tokens.findByMemberIdIn(listOf(member, MemberId(2))).map { it.id!!.value })
            .containsExactlyInAnyOrder(kept, others)
    }

    @Test
    fun `없는 작업은 선점하지 못한다`() {
        assertThat(processor.process(InboxPushDeliveryId(999))).isEqualTo(InboxPushProcessResult.NOT_CLAIMED)
    }

    private fun processor(guards: List<InboxPushSendGuard> = emptyList()) =
        InboxPushDeliveryProcessor(
            inboxPushDeliveryPersistencePort = deliveries,
            notificationPersistencePort = tokens,
            memberPersistencePort = InboxPushTestSupport.members(withdrawn),
            inboxPushProviderPort = provider,
            guards = guards,
            transactionTemplate = InboxPushTestSupport.transactionTemplate(transactions),
            clock = clock,
        )

    /** 한 요청에 담을 수 있는 수보다 하나 많은 기기를 등록한다. */
    private fun registerOverOneBatch(): List<String> = (1..InboxPushPolicy.SEND_BATCH_SIZE + 1).map { "token-%03d".format(it) }.onEach { tokens.register(member, it) }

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

    /** [action] 을 실행하는 동안 처리기가 남긴 로그를 모은다. */
    private fun capturingLogs(action: () -> Unit): List<ILoggingEvent> {
        val logger = LoggerFactory.getLogger(InboxPushDeliveryProcessor::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            action()
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.toList()
    }

    private fun device(token: String) = deliveries.device(InboxPushDeviceToken.hash(token))

    /** 서버 프로세스가 죽는 상황을 흉내 낸다. 처리기가 잡아서 정리하지 못하도록 Error 로 둔다. */
    private class ProcessKilled : Error()
}
