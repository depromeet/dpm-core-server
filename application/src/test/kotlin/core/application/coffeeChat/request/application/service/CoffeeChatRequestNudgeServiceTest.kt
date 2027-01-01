package core.application.coffeeChat.request.application.service

import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationTarget
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 직접 콕 찌르기의 조건·한 번 제한·알림과, 상세·알림함의 행동 목록 반영. 실제 잠금과 동시성은 MySQL 통합 테스트에서 본다. */
class CoffeeChatRequestNudgeServiceTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val service = fixture.nudgeService
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2)
    private val stranger = fixture.deeper(3)

    @Test
    fun `신청 후 정확히 48시간이 되면 콕 찌를 수 있고 응답할 회원의 알림함에만 알림이 생긴다`() {
        val request = pending()
        fixture.clock.now = hours(48)

        val response = service.nudge(requester, request.requireId())

        assertThat(response.requestId).isEqualTo(1L)
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(response.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        val record = fixture.reminders.all().single()
        assertThat(record.kind).isEqualTo(CoffeeChatReminderKind.NUDGE)
        assertThat(record.roundNo).isEqualTo(1)
        assertThat(record.processedAt).isEqualTo(hours(48))
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(receiver)
        assertThat(notification.type).isEqualTo("REQUEST_NUDGED")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.REMINDER)
        assertThat(notification.target).isEqualTo(InboxNotificationTarget("COFFEE_CHAT_REQUEST", 1L))
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        assertThat(notification.occurredAt).isEqualTo(hours(48))
        // 직접 콕 찌르기는 알림함에만 남긴다.
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.notificationCalls.single().second.dedupKey).isEqualTo("coffee-chat:request:1:round:1:nudged")
        // 신청의 상태는 그대로다.
        assertThat(fixture.requests.get(request.requireId()).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(fixture.requests.get(request.requireId()).statusChangedAt).isEqualTo(request.statusChangedAt)
    }

    @Test
    fun `두 회원 행을 오름차순으로 잠근 뒤 신청을 다시 읽고 나서 기록한다`() {
        val request = fixture.existingRequest(requesterId = 2, receiverId = 1, requestedAt = NOW)
        fixture.clock.now = hours(48)

        service.nudge(receiver, request.requireId())

        assertThat(fixture.events).containsExactly("findById:1", "lock:1", "lock:2", "findById:1", "remind:NUDGE:1")
    }

    @Test
    fun `신청 후 48시간이 되기 전에는 찌를 수 없다`() {
        val request = pending()
        fixture.clock.now = hours(48).minus(1, ChronoUnit.MICROS)

        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(TOO_EARLY)

        assertNothingRecorded()
    }

    @Test
    fun `한 번 찌른 신청은 다시 찌를 수 없고 알림도 늘지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        service.nudge(requester, request.requireId())

        fixture.clock.now = hours(100)
        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(ALREADY_NUDGED)

        assertThat(fixture.reminders.all()).hasSize(1)
        assertThat(fixture.reminders.all().single().processedAt).isEqualTo(hours(48))
        assertThat(fixture.notificationCalls).hasSize(1)
        assertThat(fixture.inbox.all()).hasSize(1)
    }

    @Test
    fun `받은 회원은 찌를 수 없고 당사자가 아니면 없는 신청과 구별되지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)

        assertThat(codeOf { service.nudge(receiver, request.requireId()) }).isEqualTo(NOT_REQUESTER)
        assertThat(codeOf { service.nudge(stranger, request.requireId()) }).isEqualTo(NOT_FOUND)
        assertThat(codeOf { service.nudge(requester, CoffeeChatRequestId(999)) }).isEqualTo(NOT_FOUND)

        assertNothingRecorded()
        // 당사자가 아니면 회원 행을 잠그지 않는다.
        assertThat(fixture.events.filter { it.startsWith("lock:") }).containsExactly("lock:1", "lock:2")
    }

    @Test
    fun `응답 기한이 된 순간부터는 만료로 거절한다`() {
        val request = pending()

        fixture.clock.now = DUE_AT.minus(1, ChronoUnit.MICROS)
        service.nudge(requester, request.requireId())

        val other = fixture.existingRequest(1, 3, requestedAt = NOW)
        fixture.clock.now = DUE_AT
        assertThat(codeOf { service.nudge(requester, other.requireId()) }).isEqualTo(EXPIRED)
        assertThat(fixture.reminders.all()).hasSize(1)
    }

    @Test
    fun `이미 끝난 신청은 찌를 수 없다`() {
        fixture.clock.now = hours(48)
        mapOf(
            CoffeeChatRequestStatus.CONFIRMED to PROCESSED,
            CoffeeChatRequestStatus.REJECTED to PROCESSED,
            CoffeeChatRequestStatus.WITHDRAWN to PROCESSED,
            CoffeeChatRequestStatus.EXPIRED to EXPIRED,
        ).forEach { (status, code) ->
            val request = fixture.existingRequest(1, 2, status = status, requestedAt = NOW)

            assertThat(codeOf { service.nudge(requester, request.requireId()) }).describedAs("$status").isEqualTo(code)
        }
        assertNothingRecorded()
    }

    @Test
    fun `잠금을 기다리는 동안 상대가 응답했으면 바뀐 상태를 보고 거절한다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        whenLocked { fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.REJECTED, hours(48)) }

        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(PROCESSED)

        assertNothingRecorded()
    }

    @Test
    fun `잠금을 기다리는 동안 내가 탈퇴했거나 지워졌으면 찌르지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)

        fixture.members.onLock = { lockedId -> if (lockedId == 1L) fixture.memberRow(1, status = MemberStatus.WITHDRAWN) }
        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(MEMBER_NOT_FOUND)
        fixture.members.onLock = { lockedId -> if (lockedId == 1L) fixture.members.profiles.remove(1L) }
        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(MEMBER_NOT_FOUND)

        assertNothingRecorded()
    }

    @Test
    fun `잠금을 기다리는 동안 신청이 지워졌으면 없는 신청으로 답한다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        whenLocked { fixture.requests.delete(request.requireId()) }

        assertThat(codeOf { service.nudge(requester, request.requireId()) }).isEqualTo(NOT_FOUND)

        assertNothingRecorded()
    }

    @Test
    fun `상대가 탈퇴한 신청도 찌를 수 있다`() {
        val request = pending()
        fixture.memberRow(2, status = MemberStatus.WITHDRAWN, deletedAt = NOW)
        fixture.clock.now = hours(48)

        service.nudge(requester, request.requireId())

        assertThat(fixture.reminders.all()).hasSize(1)
        assertThat(fixture.inbox.all().single().recipientId).isEqualTo(receiver)
    }

    @Test
    fun `상세의 행동 목록에 48시간 뒤부터 콕 찌르기가 생기고 찌른 뒤에는 사라진다`() {
        val request = pending()

        fixture.clock.now = hours(48).minus(1, ChronoUnit.MICROS)
        assertThat(detailActions(requester, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        // 찌를 조건이 안 되는 동안에는 찌른 기록을 읽지 않는다.
        assertThat(fixture.reminders.recordQueries.flatten()).isEmpty()

        fixture.clock.now = hours(48)
        assertThat(detailActions(requester, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertThat(detailActions(receiver, request)).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)

        service.nudge(requester, request.requireId())
        assertThat(detailActions(requester, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW)

        fixture.clock.now = DUE_AT
        assertThat(detailActions(requester, request)).isEmpty()
    }

    @Test
    fun `알림함의 행동 목록도 상세와 같고 찌른 기록은 한 번에 읽는다`() {
        val first = pending()
        val second = fixture.existingRequest(1, 3, requestedAt = NOW)
        val young = fixture.existingRequest(1, 2, requestedAt = hours(40))
        fixture.clock.now = hours(48)
        service.nudge(requester, first.requireId())
        fixture.reminders.recordQueries.clear()
        val targets = listOf(first, second, young).map { InboxNotificationTarget("COFFEE_CHAT_REQUEST", it.requireId().value) }

        val states = fixture.actionResolver.resolve(requester, targets.toSet())

        assertThat(states.getValue(targets[0]).availableActions).containsExactly("WITHDRAW")
        assertThat(states.getValue(targets[1]).availableActions).containsExactly("WITHDRAW", "NUDGE")
        assertThat(states.getValue(targets[2]).availableActions).containsExactly("WITHDRAW")
        assertThat(fixture.reminders.recordQueries).hasSize(1)
        // 48시간이 안 된 신청은 기록 조회 대상에서도 빠진다.
        assertThat(fixture.reminders.recordQueries.single()).containsExactlyInAnyOrder(1L, 2L)
        targets.zip(listOf(first, second, young)).forEach { (target, request) ->
            assertThat(states.getValue(target).availableActions).isEqualTo(detailActions(requester, request).map { it.name })
        }
    }

    @Test
    fun `다른 회차에서 찌른 기록은 지금 회차의 콕 찌르기를 막지 않는다`() {
        val request = pending()
        fixture.reminders.put(request.requireId(), CoffeeChatReminderKind.NUDGE, hours(10), roundNo = 2)
        fixture.clock.now = hours(48)

        assertThat(detailActions(requester, request)).contains(CoffeeChatRequestAction.NUDGE)
        service.nudge(requester, request.requireId())

        assertThat(fixture.reminders.all().map { it.roundNo }).containsExactlyInAnyOrder(1, 2)
    }

    private fun pending(): CoffeeChatRequest = fixture.existingRequest(requesterId = 1, receiverId = 2, requestedAt = NOW)

    private fun detailActions(
        viewer: MemberId,
        request: CoffeeChatRequest,
    ): List<CoffeeChatRequestAction> = fixture.queryService.getDetail(viewer, request.requireId()).availableActions

    private fun hours(hours: Long): Instant = NOW.plus(Duration.ofHours(hours))

    /** 두 회원 행을 모두 잠근 직후(신청을 다시 읽기 전)에 [change] 를 한 번 실행한다. */
    private fun whenLocked(change: () -> Unit) {
        var locked = 0
        fixture.members.onLock = {
            if (++locked == 2) change()
        }
    }

    private fun assertNothingRecorded() {
        assertThat(fixture.reminders.all()).isEmpty()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }

    private companion object {
        val DUE_AT: Instant = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        const val NOT_REQUESTER = "COFFEE_CHAT_REQUEST-403-03"
        const val EXPIRED = "COFFEE_CHAT_REQUEST-409-07"
        const val PROCESSED = "COFFEE_CHAT_REQUEST-409-08"
        const val TOO_EARLY = "COFFEE_CHAT_REQUEST-409-13"
        const val ALREADY_NUDGED = "COFFEE_CHAT_REQUEST-409-14"
        const val MEMBER_NOT_FOUND = "MEMBER-404-04"
    }
}
