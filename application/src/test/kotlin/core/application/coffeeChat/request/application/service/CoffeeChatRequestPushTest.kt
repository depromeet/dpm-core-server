package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration

/**
 * 어떤 사건에 OS 푸시를 붙이는지와 그 유효 시각, 발송 직전 재검사.
 * 발송 작업이 같은 트랜잭션에서 만들어지고 롤백되는지, 실제 발송 경로에서 걸러지는지는 MySQL 통합 테스트에서 본다.
 */
class CoffeeChatRequestPushTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2)
    private val guard = fixture.pushSendGuard

    @Test
    fun `신청하면 신청 도착 알림에만 푸시를 붙이고 응답 기한까지 유효하다`() {
        fixture.commandService.create(requester, body())

        val push = fixture.pushCalls.single()
        assertThat(push.recipientId).isEqualTo(receiver)
        assertThat(push.draft.type).isEqualTo("REQUEST_RECEIVED")
        assertThat(push.draft.pushRequested).isTrue()
        assertThat(push.options.sendAt).isNull()
        assertThat(push.options.validUntil).isEqualTo(NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD))
        assertThat(fixture.inbox.all().filter { it.pushRequested }.map { it.type }).containsExactly("REQUEST_RECEIVED")
        assertThat(fixture.inbox.all().filter { !it.pushRequested }.map { it.type }).containsExactly("REQUEST_SENT")
    }

    @Test
    fun `확정하면 두 당사자에게 푸시를 붙이고 약속 시작 시각까지 유효하다`() {
        val request = fixture.existingRequest(1, 2)

        fixture.responseService.accept(receiver, request.requireId(), CoffeeChatRequestAcceptRequest(MONDAY_19))

        assertThat(fixture.pushCalls.map { it.recipientId }).containsExactly(requester, receiver)
        fixture.pushCalls.forEach {
            assertThat(it.draft.type).isEqualTo("REQUEST_CONFIRMED")
            assertThat(it.options.sendAt).isNull()
            assertThat(it.options.validUntil).isEqualTo(FIRST_PROPOSED_AT)
        }
    }

    @Test
    fun `거절하면 신청자에게 푸시를 붙이고 거절한 시각부터 24시간 유효하다`() {
        val request = fixture.existingRequest(1, 2)

        fixture.responseService.reject(
            receiver,
            request.requireId(),
            CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.NO_CAPACITY, null),
        )

        val push = fixture.pushCalls.single()
        assertThat(push.recipientId).isEqualTo(requester)
        assertThat(push.draft.type).isEqualTo("REQUEST_REJECTED")
        assertThat(push.options.validUntil).isEqualTo(NOW.plus(Duration.ofHours(24)))
    }

    @Test
    fun `최초 열람과 철회는 알림함에만 남긴다`() {
        val request = fixture.existingRequest(1, 2)

        fixture.responseService.recordFirstView(receiver, request.requireId())
        fixture.responseService.withdraw(requester, request.requireId())

        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.inbox.all().map { it.type }).containsExactlyInAnyOrder("REQUEST_VIEWED", "REQUEST_WITHDRAWN")
        assertThat(fixture.inbox.all()).noneMatch { it.pushRequested }
    }

    @Test
    fun `발송 직전 재검사는 커피챗 영역을 맡는다`() {
        assertThat(guard.area).isEqualTo(InboxNotificationArea.COFFEE_CHAT)
    }

    @Test
    fun `신청 도착 푸시는 발송 직전에 신청이 아직 대기인지 다시 본다`() {
        val request = fixture.existingRequest(1, 2)
        val target = target(request)

        assertThat(guard.canSend(receiver, "REQUEST_RECEIVED", target)).isTrue()

        fixture.responseService.withdraw(requester, request.requireId())
        assertThat(guard.canSend(receiver, "REQUEST_RECEIVED", target)).isFalse()
    }

    @Test
    fun `응답 기한이 지난 신청의 도착 푸시와 응답 리마인드는 보내지 않는다`() {
        val request = fixture.existingRequest(1, 2, requestedAt = NOW)
        val target = target(request)

        fixture.clock.now = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD).minusSeconds(1)
        assertThat(guard.canSend(receiver, "REQUEST_RECEIVED", target)).isTrue()
        assertThat(guard.canSend(receiver, "REQUEST_RESPONSE_REMINDER", target)).isTrue()

        fixture.clock.now = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        assertThat(guard.canSend(receiver, "REQUEST_RECEIVED", target)).isFalse()
        assertThat(guard.canSend(receiver, "REQUEST_RESPONSE_REMINDER", target)).isFalse()
    }

    @Test
    fun `이미 응답된 신청의 응답 리마인드는 보내지 않는다`() {
        val request = fixture.existingRequest(1, 2)
        val target = target(request)
        assertThat(guard.canSend(receiver, "REQUEST_RESPONSE_REMINDER", target)).isTrue()

        fixture.responseService.accept(receiver, request.requireId(), CoffeeChatRequestAcceptRequest(MONDAY_19))

        assertThat(guard.canSend(receiver, "REQUEST_RESPONSE_REMINDER", target)).isFalse()
        assertThat(guard.canSend(receiver, "REQUEST_CONFIRMED", target)).isTrue()
        assertThat(guard.canSend(requester, "MEETING_EVE_REMINDER", target)).isTrue()
        assertThat(guard.canSend(requester, "MEETING_DAY_REMINDER", target)).isTrue()
    }

    @Test
    fun `확정 상태가 아니게 된 신청의 만남 리마인드는 보내지 않는다`() {
        val request = fixture.existingRequest(1, 2, status = CoffeeChatRequestStatus.CONFIRMED)
        val target = target(request)
        fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.WITHDRAWN, NOW)

        assertThat(guard.canSend(requester, "MEETING_EVE_REMINDER", target)).isFalse()
        assertThat(guard.canSend(receiver, "MEETING_DAY_REMINDER", target)).isFalse()
        assertThat(guard.canSend(receiver, "REQUEST_CONFIRMED", target)).isFalse()
    }

    @Test
    fun `지워진 신청과 당사자가 아닌 수신자에게는 보내지 않는다`() {
        val request = fixture.existingRequest(1, 2)
        val target = target(request)
        val stranger = fixture.deeper(3)

        assertThat(guard.canSend(stranger, "REQUEST_RECEIVED", target)).isFalse()

        fixture.requests.delete(request.requireId())
        assertThat(guard.canSend(receiver, "REQUEST_RECEIVED", target)).isFalse()
        assertThat(guard.canSend(receiver, "REQUEST_SENT", target)).isFalse()
    }

    @Test
    fun `신청이 아닌 종류의 원본은 막지 않고 신청을 읽지도 않는다`() {
        fixture.events.clear()

        assertThat(guard.canSend(receiver, "REVIEW_REQUESTED", InboxNotificationTarget("COFFEE_CHAT_REVIEW", 7L))).isTrue()

        assertThat(fixture.events).isEmpty()
    }

    private fun target(request: CoffeeChatRequest) = InboxNotificationTarget("COFFEE_CHAT_REQUEST", request.requireId().value)
}
