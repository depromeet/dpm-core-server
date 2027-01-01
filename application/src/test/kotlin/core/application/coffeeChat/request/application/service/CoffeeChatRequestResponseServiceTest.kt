package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.SECOND_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberStatus
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CoffeeChatRequestResponseServiceTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val service = fixture.responseService
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2)
    private val stranger = fixture.deeper(3)

    // ---------- 최초 열람 ----------

    @Test
    fun `받은 회원이 처음 열면 열람 시각을 남기고 신청자에게 알림이 한 건 생긴다`() {
        val request = pending()

        service.recordFirstView(receiver, request.requireId())

        assertThat(stored(request).firstViewedAt).isEqualTo(NOW)
        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(stored(request).statusChangedAt).isEqualTo(request.statusChangedAt)
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(requester)
        assertThat(notification.type).isEqualTo("REQUEST_VIEWED")
        assertThat(notification.area).isEqualTo(InboxNotificationArea.COFFEE_CHAT)
        // 신청한 회원에게는 "보낸" 신청의 소식이다.
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(notification.target.type).isEqualTo("COFFEE_CHAT_REQUEST")
        assertThat(notification.target.id).isEqualTo(request.requireId().value)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(notification.occurredAt).isEqualTo(NOW)
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.notificationCalls.single().second.dedupKey).isEqualTo("coffee-chat:request:1:viewed")
    }

    @Test
    fun `다시 열어도 열람 시각은 처음 값이고 알림을 다시 기록하지 않는다`() {
        val request = pending()
        service.recordFirstView(receiver, request.requireId())
        val eventsAfterFirst = fixture.events.size

        fixture.clock.now = NOW.plusSeconds(3600)
        repeat(3) { service.recordFirstView(receiver, request.requireId()) }

        assertThat(stored(request).firstViewedAt).isEqualTo(NOW)
        assertThat(fixture.notificationCalls).hasSize(1)
        // 이미 열람한 신청은 회원 행을 잠그지 않고 끝낸다.
        assertThat(fixture.events.drop(eventsAfterFirst)).containsOnly("findById:1")
    }

    @Test
    fun `신청한 회원이 열람을 기록하면 아무것도 하지 않고 성공한다`() {
        val request = pending()

        service.recordFirstView(requester, request.requireId())

        assertThat(stored(request).firstViewedAt).isNull()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).containsExactly("findById:1")
    }

    @Test
    fun `당사자가 아닌 회원의 열람과 없는 신청의 열람은 같은 404 다`() {
        val request = pending()

        assertThat(codeOf { service.recordFirstView(stranger, request.requireId()) }).isEqualTo(NOT_FOUND)
        assertThat(codeOf { service.recordFirstView(receiver, CoffeeChatRequestId(999)) }).isEqualTo(NOT_FOUND)

        assertThat(stored(request).firstViewedAt).isNull()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).noneMatch { it.startsWith("lock:") }
    }

    @Test
    fun `열람하지 않은 신청의 응답 기한이 지났으면 열람을 기록하지 않고 409-07 이다`() {
        val dueAt = NOW.plusSeconds(600)
        val request = pending(responseDueAt = dueAt)

        fixture.clock.now = dueAt
        assertThat(codeOf { service.recordFirstView(receiver, request.requireId()) }).isEqualTo(EXPIRED)
        assertThat(stored(request).firstViewedAt).isNull()
        assertThat(fixture.notificationCalls).isEmpty()

        // 기한 직전에는 기록한다.
        fixture.clock.now = dueAt.minusNanos(1_000)
        service.recordFirstView(receiver, request.requireId())
        assertThat(stored(request).firstViewedAt).isEqualTo(dueAt.minusNanos(1_000))
        assertThat(fixture.notificationCalls).hasSize(1)
    }

    @Test
    fun `배치가 만료로 바꾼 신청도 열람하지 않았으면 409-07 이다`() {
        val request = existing(CoffeeChatRequestStatus.EXPIRED)

        assertThat(codeOf { service.recordFirstView(receiver, request.requireId()) }).isEqualTo(EXPIRED)
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `열람하지 않은 채 끝난 신청에는 열람을 기록하지 않고 성공한다`() {
        listOf(
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = existing(status)

            service.recordFirstView(receiver, request.requireId())

            assertThat(stored(request).firstViewedAt).describedAs(status.name).isNull()
        }
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).noneMatch { it.startsWith("view:") }
    }

    @Test
    fun `이미 열람한 신청은 기한이 지난 뒤에 다시 열어도 성공한다`() {
        val request = pending(responseDueAt = NOW.plusSeconds(600))
        service.recordFirstView(receiver, request.requireId())

        fixture.clock.now = NOW.plusSeconds(601)
        service.recordFirstView(receiver, request.requireId())

        assertThat(stored(request).firstViewedAt).isEqualTo(NOW)
        assertThat(fixture.notificationCalls).hasSize(1)
    }

    @Test
    fun `열람 기록도 두 회원 행을 ID 오름차순으로 잠근 뒤 신청을 다시 읽고 판정한다`() {
        fixture.deeper(5)
        val request = fixture.existingRequest(requesterId = 5, receiverId = 2)

        service.recordFirstView(receiver, request.requireId())

        assertThat(fixture.events).containsExactly("findById:1", "lock:2", "lock:5", "findById:1", "view:1")
    }

    @Test
    fun `잠금을 기다리는 동안 다른 요청이 먼저 열람을 기록했으면 알림을 다시 만들지 않는다`() {
        val request = pending()
        val firstViewedAt = NOW.minusSeconds(1)
        whenLocked { fixture.requests.markFirstViewed(request.requireId(), firstViewedAt) }

        service.recordFirstView(receiver, request.requireId())

        assertThat(stored(request).firstViewedAt).isEqualTo(firstViewedAt)
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `열람 시각이 실제로 저장되지 않았으면 알리지 않는다`() {
        val request = pending()
        fixture.requests.rejectUpdates = true

        service.recordFirstView(receiver, request.requireId())

        assertThat(stored(request).firstViewedAt).isNull()
        assertThat(fixture.notificationCalls).isEmpty()
    }

    // ---------- 수락 ----------

    @Test
    fun `응답자가 후보 하나를 고르면 일정이 확정된다`() {
        val request = pending()

        val response = service.accept(receiver, request.requireId(), accept(MONDAY_20))

        val stored = stored(request)
        assertThat(stored.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(stored.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(stored.statusChangedAt).isEqualTo(NOW)
        assertThat(response.requestId).isEqualTo(request.requireId().value)
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(response.statusChangedAt).isEqualTo(NOW)
        assertThat(response.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(response.availableActions).isEmpty()
    }

    @Test
    fun `고른 후보는 어떤 오프셋으로 보내도 같은 순간으로 본다`() {
        listOf("2027-01-04T19:00:00+09:00", "2027-01-04T10:00:00Z", "2027-01-04T05:00:00-05:00").forEach { text ->
            val request = fixture.existingRequest(requesterId = 1, receiverId = 2, firstProposedAt = FIRST_PROPOSED_AT)

            val response = service.accept(receiver, request.requireId(), accept(text))

            assertThat(response.confirmedStartAt).describedAs(text).isEqualTo(FIRST_PROPOSED_AT)
            // 다음 반복이 같은 시각의 확정 약속에 걸리지 않게 지워 둔다.
            fixture.requests.delete(request.requireId())
        }
    }

    @Test
    fun `확정되면 두 당사자의 알림함에 알림이 한 건씩 생긴다`() {
        val request = pending()

        service.accept(receiver, request.requireId(), accept())

        val notifications = fixture.inbox.all()
        assertThat(notifications).hasSize(2)
        val toRequester = notifications.single { it.recipientId == requester }
        val toReceiver = notifications.single { it.recipientId == receiver }
        assertThat(toRequester.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(toRequester.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(toReceiver.category).isEqualTo(InboxNotificationCategory.RECEIVED)
        assertThat(toReceiver.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        notifications.forEach {
            assertThat(it.type).isEqualTo("REQUEST_CONFIRMED")
            assertThat(it.target.type).isEqualTo("COFFEE_CHAT_REQUEST")
            assertThat(it.target.id).isEqualTo(request.requireId().value)
            assertThat(it.occurredAt).isEqualTo(NOW)
            assertThat(it.pushRequested).isFalse()
        }
        assertThat(fixture.notificationCalls.map { it.second.dedupKey }).containsOnly("coffee-chat:request:1:confirmed")
    }

    @Test
    fun `확정 알림은 수신자 ID 오름차순으로 기록한다`() {
        fixture.deeper(5)
        val request = fixture.existingRequest(requesterId = 5, receiverId = 2)

        service.accept(receiver, request.requireId(), accept())

        assertThat(fixture.notificationCalls.map { it.first.value }).containsExactly(2L, 5L)
    }

    @Test
    fun `같은 후보로 다시 수락하면 지금 상태를 그대로 돌려주고 아무것도 바꾸지 않는다`() {
        val request = pending()
        val first = service.accept(receiver, request.requireId(), accept(MONDAY_19))
        val eventsAfterFirst = fixture.events.size

        fixture.clock.now = NOW.plusSeconds(3600)
        val again = service.accept(receiver, request.requireId(), accept("2027-01-04T10:00:00Z"))

        assertThat(again).isEqualTo(first)
        assertThat(stored(request).statusChangedAt).isEqualTo(NOW)
        assertThat(fixture.notificationCalls).hasSize(2)
        assertThat(fixture.events.drop(eventsAfterFirst)).noneMatch { it.startsWith("confirm:") }
        // 약속 시각이 지난 뒤, 응답 기한이 지난 뒤에 다시 보내도 같다.
        fixture.clock.now = request.responseDueAt.plusSeconds(1)
        assertThat(service.accept(receiver, request.requireId(), accept(MONDAY_19))).isEqualTo(first)
    }

    @Test
    fun `확정된 신청에 다른 후보로 다시 수락하면 409-08 이다`() {
        val request = pending()
        service.accept(receiver, request.requireId(), accept(MONDAY_19))

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept(MONDAY_20)) }).isEqualTo(PROCESSED)

        assertThat(stored(request).confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(fixture.notificationCalls).hasSize(2)
    }

    @Test
    fun `신청한 회원은 수락할 수 없고 당사자가 아닌 회원과 없는 신청은 같은 404 다`() {
        val request = pending()

        assertThat(codeOf { service.accept(requester, request.requireId(), accept()) }).isEqualTo(NOT_RESPONDER)
        assertThat(codeOf { service.accept(stranger, request.requireId(), accept()) }).isEqualTo(NOT_FOUND)
        assertThat(codeOf { service.accept(receiver, CoffeeChatRequestId(999), accept()) }).isEqualTo(NOT_FOUND)

        assertUntouched(request)
    }

    @Test
    fun `당사자가 아닌 회원에게는 신청의 상태와 무관하게 404 다`() {
        CoffeeChatRequestStatus.entries.forEach { status ->
            val request = existing(status)

            assertThat(codeOf { service.accept(stranger, request.requireId(), accept()) }).isEqualTo(NOT_FOUND)
            assertThat(codeOf { service.reject(stranger, request.requireId(), reject()) }).isEqualTo(NOT_FOUND)
            assertThat(codeOf { service.withdraw(stranger, request.requireId()) }).isEqualTo(NOT_FOUND)
            assertThat(codeOf { service.recordFirstView(stranger, request.requireId()) }).isEqualTo(NOT_FOUND)
        }
        // 당사자가 아니면 회원 행을 잠그지도 않는다.
        assertThat(fixture.events).noneMatch { it.startsWith("lock:") }
    }

    @Test
    fun `지금 회차의 후보가 아닌 일시는 409-09 다`() {
        val request = pending()

        listOf("2027-01-04T19:30:00+09:00", "2027-01-05T19:00:00+09:00", "2027-01-04T19:00:01+09:00").forEach { text ->
            assertThat(codeOf { service.accept(receiver, request.requireId(), accept(text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-409-09")
        }

        assertUntouched(request)
    }

    @Test
    fun `이미 지난 후보는 수락할 수 없고 남은 후보는 수락할 수 있다`() {
        val request = pending(responseDueAt = SECOND_PROPOSED_AT.plusSeconds(3600))

        // 후보 시각과 같은 순간도 지난 것으로 본다.
        fixture.clock.now = FIRST_PROPOSED_AT
        assertThat(codeOf { service.accept(receiver, request.requireId(), accept(MONDAY_19)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-10")
        assertUntouched(request)

        val response = service.accept(receiver, request.requireId(), accept(MONDAY_20))
        assertThat(response.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
    }

    @Test
    fun `두 후보가 모두 지나도 신청은 만료되지 않고 수락만 막힌다`() {
        val request = pending(responseDueAt = SECOND_PROPOSED_AT.plusSeconds(3600))
        fixture.clock.now = SECOND_PROPOSED_AT.plusSeconds(60)

        listOf(MONDAY_19, MONDAY_20).forEach { text ->
            assertThat(codeOf { service.accept(receiver, request.requireId(), accept(text)) })
                .isEqualTo("COFFEE_CHAT_REQUEST-409-10")
        }
        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.PENDING)

        // 거절은 응답 기한까지 할 수 있다.
        assertThat(service.reject(receiver, request.requireId(), reject()).status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
    }

    @Test
    fun `응답 기한이 된 순간부터 수락 거절 철회는 409-07 이다`() {
        val dueAt = NOW.plusSeconds(600)
        val request = pending(responseDueAt = dueAt)
        fixture.clock.now = dueAt

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo(EXPIRED)
        assertThat(codeOf { service.reject(receiver, request.requireId(), reject()) }).isEqualTo(EXPIRED)
        assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(EXPIRED)

        // 상태는 만료 배치가 바꾼다. 여기서는 건드리지 않는다.
        assertUntouched(request)
        assertThat(fixture.events).noneMatch { it.startsWith("confirm:") || it.startsWith("reject:") || it.startsWith("withdraw:") }
    }

    @Test
    fun `응답 기한 직전까지는 수락할 수 있다`() {
        // 후보 일시보다 응답 기한이 먼저 오는 일은 없지만, 경계는 기한 시각 하나로만 정해진다.
        val dueAt = NOW.plusSeconds(600)
        val request = pending(responseDueAt = dueAt)
        fixture.clock.now = dueAt.minusNanos(1_000)

        assertThat(service.accept(receiver, request.requireId(), accept()).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `배치가 만료로 바꾼 신청은 409-07 이고 거절 철회된 신청은 409-08 이다`() {
        val expired = existing(CoffeeChatRequestStatus.EXPIRED)
        val rejected = existing(CoffeeChatRequestStatus.REJECTED)
        val withdrawn = existing(CoffeeChatRequestStatus.WITHDRAWN)

        assertThat(codeOf { service.accept(receiver, expired.requireId(), accept()) }).isEqualTo(EXPIRED)
        assertThat(codeOf { service.reject(receiver, expired.requireId(), reject()) }).isEqualTo(EXPIRED)
        assertThat(codeOf { service.withdraw(requester, expired.requireId()) }).isEqualTo(EXPIRED)
        listOf(rejected, withdrawn).forEach { request ->
            assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo(PROCESSED)
            assertThat(codeOf { service.reject(receiver, request.requireId(), reject()) }).isEqualTo(PROCESSED)
            assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(PROCESSED)
        }
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `고른 일시의 형식이 틀리면 신청을 읽기 전에 400 이다`() {
        val request = pending()

        listOf("2027-01-04T19:00:00", "2027-01-04", "내일 7시", "", "1").forEach { text ->
            assertThat(codeOf { service.accept(receiver, request.requireId(), accept(text)) })
                .describedAs(text)
                .isEqualTo("COFFEE_CHAT_REQUEST-400-02")
        }
        assertThat(codeOf { service.accept(receiver, request.requireId(), CoffeeChatRequestAcceptRequest(null)) })
            .isEqualTo("GLOBAL-400-01")

        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `응답하는 회원이 현재 기수 활동 회원이 아니면 MEMBER-404-04 다`() {
        val request = pending()
        fixture.deepers.loseEligibility(receiver)

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo("MEMBER-404-04")

        assertUntouched(request)
    }

    @Test
    fun `상대가 현재 기수 활동 회원이 아니면 409-11 이다`() {
        val request = pending()
        fixture.deepers.loseEligibility(requester)

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo("COFFEE_CHAT_REQUEST-409-11")

        assertUntouched(request)
    }

    @Test
    fun `활성 기수가 없으면 이전 기수 자격이 남아 있어도 수락은 COHORT-404-1 이고 확정과 알림이 생기지 않는다`() {
        val request = pending()
        // 기수 행과 두 회원의 그 기수 활동 자격은 그대로 남아 있고 활성 기수만 없다.
        fixture.deepers.deactivateAllCohorts()
        fixture.deepers.cohortQueries.clear()

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo("COHORT-404-1")

        // 대체가 있는 조회(cohort-fallback)는 부르지 않는다.
        assertThat(fixture.deepers.cohortQueries).containsExactly("cohort")
        assertUntouched(request)
    }

    @Test
    fun `이미 확정된 신청에 같은 후보로 다시 보내면 활성 기수가 없어졌어도 활성 기수를 읽지 않고 확정 상태를 돌려준다`() {
        val request = pending()
        val first = service.accept(receiver, request.requireId(), accept(MONDAY_19))
        fixture.deepers.deactivateAllCohorts()
        fixture.deepers.cohortQueries.clear()

        assertThat(service.accept(receiver, request.requireId(), accept(MONDAY_19))).isEqualTo(first)

        assertThat(fixture.deepers.cohortQueries).isEmpty()
        assertThat(fixture.notificationCalls).hasSize(2)
    }

    @Test
    fun `활성 기수가 없어도 거절과 철회는 활성 기수를 읽지 않고 처리한다`() {
        val rejected = pending()
        val withdrawn = pending()
        fixture.deepers.deactivateAllCohorts()
        fixture.deepers.cohortQueries.clear()

        assertThat(service.reject(receiver, rejected.requireId(), reject()).status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(service.withdraw(requester, withdrawn.requireId()).status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)

        assertThat(fixture.deepers.cohortQueries).isEmpty()
    }

    @Test
    fun `두 당사자가 커피챗을 닫거나 가능한 시간을 비워도 이미 받은 신청은 수락할 수 있다`() {
        val closed = fixture.deeper(4, open = false, availableTimes = emptyList())
        val neverSaved = fixture.deeper(5, open = null)
        val request = fixture.existingRequest(requesterId = closed.value, receiverId = neverSaved.value)

        val response = service.accept(neverSaved, request.requireId(), accept())

        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `두 당사자 중 한 명에게 같은 시작 시각의 확정 약속이 있으면 409-12 다`() {
        (4L..7L).forEach { fixture.deeper(it) }
        // 응답자(2)가 다른 신청의 받은 회원으로, 신청자(1)가 다른 신청의 신청자·받은 회원으로 확정해 둔 경우를 각각 본다.
        val cases =
            listOf(
                4L to 2L,
                2L to 4L,
                1L to 5L,
                5L to 1L,
            )
        cases.forEach { (otherRequester, otherReceiver) ->
            val other =
                fixture.existingRequest(
                    requesterId = otherRequester,
                    receiverId = otherReceiver,
                    status = CoffeeChatRequestStatus.CONFIRMED,
                    confirmedStartAt = FIRST_PROPOSED_AT,
                )
            val request = pending()

            assertThat(codeOf { service.accept(receiver, request.requireId(), accept(MONDAY_19)) })
                .describedAs("$otherRequester -> $otherReceiver")
                .isEqualTo("COFFEE_CHAT_REQUEST-409-12")
            assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
            // 겹치지 않는 다른 후보로는 확정할 수 있다.
            assertThat(service.accept(receiver, request.requireId(), accept(MONDAY_20)).confirmedStartAt)
                .isEqualTo(SECOND_PROPOSED_AT)

            fixture.requests.delete(other.requireId())
            fixture.requests.delete(request.requireId())
        }
    }

    @Test
    fun `시작 시각이 다른 확정 약속과 다른 회원들의 약속과 확정되지 않은 신청은 충돌이 아니다`() {
        (4L..7L).forEach { fixture.deeper(it) }
        // 응답자에게 30분 뒤에 시작하는 확정 약속이 있다(소요 시간이 정해지지 않아 지금은 막지 않는다).
        fixture.existingRequest(4, 2, status = CoffeeChatRequestStatus.CONFIRMED, confirmedStartAt = FIRST_PROPOSED_AT.plusSeconds(1800))
        // 두 당사자와 무관한 회원들의 같은 시각 확정 약속.
        fixture.existingRequest(6, 7, status = CoffeeChatRequestStatus.CONFIRMED, confirmedStartAt = FIRST_PROPOSED_AT)
        // 응답자가 받은, 후보 일시가 같은 다른 대기 신청.
        fixture.existingRequest(5, 2)
        val request = pending()

        val response = service.accept(receiver, request.requireId(), accept(MONDAY_19))

        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        val query = fixture.requests.conflictQueries.single()
        assertThat(query.memberIds).containsExactlyInAnyOrder(requester, receiver)
        assertThat(query.from).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(query.to).isEqualTo(FIRST_PROPOSED_AT)
    }

    @Test
    fun `수락은 두 회원 행을 ID 오름차순으로 잠근 뒤에만 판정용 조회와 변경을 한다`() {
        fixture.deeper(5)
        val request = fixture.existingRequest(requesterId = 5, receiverId = 2)

        service.accept(receiver, request.requireId(), accept())

        assertThat(fixture.events).containsExactly("findById:1", "lock:2", "lock:5", "findById:1", "conflicts:2,5", "confirm:1")
    }

    @Test
    fun `잠금을 기다리는 동안 신청자가 철회했으면 수락은 409-08 이다`() {
        val request = pending()
        whenLocked { fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.WITHDRAWN, NOW) }

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo(PROCESSED)

        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).noneMatch { it.startsWith("confirm:") }
    }

    @Test
    fun `잠금을 기다리는 동안 응답자가 수락했으면 철회와 거절은 409-08 이다`() {
        val request = pending()
        whenLocked {
            fixture.requests.confirm(request.requireId(), 1, FIRST_PROPOSED_AT, NOW)
        }

        assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(PROCESSED)
        assertThat(codeOf { service.reject(receiver, request.requireId(), reject()) }).isEqualTo(PROCESSED)

        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `잠금을 기다리는 동안 회원 영구 삭제로 신청이 지워졌으면 404 다`() {
        val request = pending()
        whenLocked { fixture.requests.delete(request.requireId()) }

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo(NOT_FOUND)
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `잠금을 기다리는 동안 요청한 회원이 탈퇴했거나 지워졌으면 MEMBER-404-04 이고 아무것도 바꾸지 않는다`() {
        val callerStates =
            listOf<Pair<String, (Long) -> Unit>>(
                "탈퇴 상태" to { id -> fixture.memberRow(id, status = MemberStatus.WITHDRAWN) },
                "삭제 시각이 있음" to { id -> fixture.memberRow(id, deletedAt = NOW) },
                "회원 행이 없음" to { id -> fixture.members.profiles.remove(id) },
            )
        val actions =
            listOf<Triple<String, Long, (CoffeeChatRequestId) -> Unit>>(
                Triple("열람", receiver.value) { id -> service.recordFirstView(receiver, id) },
                Triple("수락", receiver.value) { id -> service.accept(receiver, id, accept()) },
                Triple("거절", receiver.value) { id -> service.reject(receiver, id, reject()) },
                Triple("철회", requester.value) { id -> service.withdraw(requester, id) },
            )
        callerStates.forEach { (state, leave) ->
            actions.forEach { (action, callerId, call) ->
                fixture.memberRow(requester.value)
                fixture.memberRow(receiver.value)
                fixture.events.clear()
                val request = pending()
                // 인증과 당사자 확인은 통과했고, 그 회원 행의 잠금을 얻기 직전에 탈퇴가 커밋된 상황이다.
                fixture.members.onLock = { lockedId -> if (lockedId == callerId) leave(callerId) }

                assertThat(codeOf { call(request.requireId()) }).describedAs("$state $action").isEqualTo("MEMBER-404-04")

                assertUntouched(request)
                // 두 회원 행을 잠근 뒤 신청을 다시 읽기 전에 끝난다.
                assertThat(fixture.events).describedAs("$state $action").containsExactly("findById:${request.requireId().value}", "lock:1", "lock:2")
            }
        }
    }

    @Test
    fun `이미 확정된 신청에 같은 후보로 다시 보내도 요청한 회원이 탈퇴했으면 MEMBER-404-04 다`() {
        val request = pending()
        service.accept(receiver, request.requireId(), accept())
        fixture.memberRow(receiver.value, status = MemberStatus.WITHDRAWN, deletedAt = NOW)

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo("MEMBER-404-04")
    }

    @Test
    fun `상대가 탈퇴했거나 회원 행이 없어도 거절과 철회는 처리된다`() {
        listOf<Pair<String, (Long) -> Unit>>(
            "탈퇴" to { id -> fixture.memberRow(id, status = MemberStatus.WITHDRAWN, deletedAt = NOW) },
            "회원 행 없음" to { id -> fixture.members.profiles.remove(id) },
        ).forEach { (state, leave) ->
            fixture.memberRow(requester.value)
            fixture.memberRow(receiver.value)
            val toReject = pending()
            leave(requester.value)
            assertThat(service.reject(receiver, toReject.requireId(), reject()).status).describedAs("$state 거절").isEqualTo(CoffeeChatRequestStatus.REJECTED)

            fixture.memberRow(requester.value)
            val toWithdraw = pending()
            leave(receiver.value)
            assertThat(service.withdraw(requester, toWithdraw.requireId()).status).describedAs("$state 철회").isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        }
    }

    @Test
    fun `상태 변경이 실제로 적용되지 않았으면 409-08 이고 알리지 않는다`() {
        val request = pending()
        fixture.requests.rejectUpdates = true

        assertThat(codeOf { service.accept(receiver, request.requireId(), accept()) }).isEqualTo(PROCESSED)
        assertThat(codeOf { service.reject(receiver, request.requireId(), reject()) }).isEqualTo(PROCESSED)
        assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(PROCESSED)

        assertUntouched(request)
    }

    // ---------- 거절 ----------

    @Test
    fun `응답자가 거절하면 사유를 저장하고 신청자에게 알림이 한 건 생긴다`() {
        val request = pending()

        val response = service.reject(receiver, request.requireId(), reject(CoffeeChatRejectReason.NO_CAPACITY))

        val stored = stored(request)
        assertThat(stored.status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(stored.statusChangedAt).isEqualTo(NOW)
        assertThat(stored.confirmedStartAt).isNull()
        val rejection = fixture.requests.rejections.getValue(request.requireId().value)
        assertThat(rejection.reason).isEqualTo(CoffeeChatRejectReason.NO_CAPACITY)
        assertThat(rejection.detail).isNull()
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(response.statusChangedAt).isEqualTo(NOW)
        assertThat(response.confirmedStartAt).isNull()
        assertThat(response.availableActions).isEmpty()
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(requester)
        assertThat(notification.type).isEqualTo("REQUEST_REJECTED")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.notificationCalls.single().second.dedupKey).isEqualTo("coffee-chat:request:1:rejected")
    }

    @Test
    fun `직접 입력 사유는 받은 글 그대로 저장한다`() {
        val request = pending()
        val detail = "  이번 달은 일정이 꽉 찼어요 "

        service.reject(receiver, request.requireId(), reject(CoffeeChatRejectReason.CUSTOM, detail))

        val rejection = fixture.requests.rejections.getValue(request.requireId().value)
        assertThat(rejection.reason).isEqualTo(CoffeeChatRejectReason.CUSTOM)
        assertThat(rejection.detail).isEqualTo(detail)
    }

    @Test
    fun `거절 사유 규칙에 어긋나면 신청을 읽기 전에 400 이다`() {
        val request = pending()

        listOf(
            reject(CoffeeChatRejectReason.CUSTOM, null),
            reject(CoffeeChatRejectReason.CUSTOM, ""),
            reject(CoffeeChatRejectReason.CUSTOM, "   "),
            reject(CoffeeChatRejectReason.CUSTOM, "가".repeat(301)),
            reject(CoffeeChatRejectReason.CUSTOM, "어려워요\uD83D"),
            reject(CoffeeChatRejectReason.SCHEDULE_MISMATCH, "그날은 안 돼요"),
            reject(CoffeeChatRejectReason.DIFFERENT_INTEREST, ""),
        ).forEach { body ->
            assertThat(codeOf { service.reject(receiver, request.requireId(), body) })
                .describedAs("${body.reason}")
                .isEqualTo("COFFEE_CHAT_REQUEST-400-11")
        }
        assertThat(codeOf { service.reject(receiver, request.requireId(), CoffeeChatRequestRejectRequest(null, null)) })
            .isEqualTo("GLOBAL-400-01")

        assertThat(fixture.events).isEmpty()
        assertThat(fixture.requests.rejections).isEmpty()
    }

    @Test
    fun `직접 입력 사유는 300자까지 받는다`() {
        val request = pending()

        service.reject(receiver, request.requireId(), reject(CoffeeChatRejectReason.CUSTOM, "가".repeat(300)))

        assertThat(fixture.requests.rejections.getValue(request.requireId().value).detail).hasSize(300)
    }

    @Test
    fun `신청한 회원은 거절할 수 없고 이미 거절한 신청을 다시 거절하면 409-08 이다`() {
        val request = pending()

        assertThat(codeOf { service.reject(requester, request.requireId(), reject()) }).isEqualTo(NOT_RESPONDER)
        assertUntouched(request)

        service.reject(receiver, request.requireId(), reject(CoffeeChatRejectReason.NO_CAPACITY))
        assertThat(codeOf { service.reject(receiver, request.requireId(), reject(CoffeeChatRejectReason.CUSTOM, "다시")) })
            .isEqualTo(PROCESSED)
        // 처음 사유가 그대로 남는다.
        assertThat(fixture.requests.rejections.getValue(request.requireId().value).reason)
            .isEqualTo(CoffeeChatRejectReason.NO_CAPACITY)
        assertThat(fixture.notificationCalls).hasSize(1)
    }

    @Test
    fun `거절은 현재 기수 활동 자격과 일정 충돌을 보지 않는다`() {
        val request = pending()
        fixture.deepers.loseEligibility(receiver)
        fixture.deepers.loseEligibility(requester)

        assertThat(service.reject(receiver, request.requireId(), reject()).status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(fixture.requests.conflictQueries).isEmpty()
    }

    @Test
    fun `거절된 시각부터 7일 동안 신청자는 같은 상대에게 다시 신청할 수 없다`() {
        val created = fixture.commandService.create(requester, body()).response
        val rejectedAt = NOW.plusSeconds(3 * 3600)
        fixture.clock.now = rejectedAt
        service.reject(receiver, CoffeeChatRequestId(created.requestId), reject())

        // 재신청 제한은 신청 시각이 아니라 거절 시각부터 센다.
        val eligibility = { fixture.deepers.queryService.getDeeperCard(requester, receiver).requestEligibility }
        assertThat(eligibility().blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(eligibility().reapplyAvailableAt).isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        fixture.clock.now = NOW.plus(Duration.ofDays(7)).plusSeconds(60)
        assertThat(codeOf { fixture.commandService.create(requester, bodyAt(MONDAY_NEXT_19, MONDAY_NEXT_20)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-04")

        fixture.clock.now = rejectedAt.plus(Duration.ofDays(7))
        assertThat(fixture.commandService.create(requester, bodyAt(MONDAY_NEXT_19, MONDAY_NEXT_20)).created).isTrue()
    }

    // ---------- 철회 ----------

    @Test
    fun `신청한 회원이 철회하면 철회 상태가 되고 받은 회원에게 알림이 한 건 생긴다`() {
        val request = pending()

        val response = service.withdraw(requester, request.requireId())

        val stored = stored(request)
        assertThat(stored.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(stored.statusChangedAt).isEqualTo(NOW)
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(response.availableActions).isEmpty()
        assertThat(response.confirmedStartAt).isNull()
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(receiver)
        assertThat(notification.type).isEqualTo("REQUEST_WITHDRAWN")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.RECEIVED)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.notificationCalls.single().second.dedupKey).isEqualTo("coffee-chat:request:1:withdrawn")
    }

    @Test
    fun `받은 회원은 철회할 수 없고 다시 철회하면 409-08 이다`() {
        val request = pending()

        assertThat(codeOf { service.withdraw(receiver, request.requireId()) }).isEqualTo("COFFEE_CHAT_REQUEST-403-02")
        assertUntouched(request)

        service.withdraw(requester, request.requireId())
        assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(PROCESSED)
        assertThat(fixture.notificationCalls).hasSize(1)
    }

    @Test
    fun `확정된 약속은 철회로 취소할 수 없다`() {
        val request = pending()
        service.accept(receiver, request.requireId(), accept())

        assertThat(codeOf { service.withdraw(requester, request.requireId()) }).isEqualTo(PROCESSED)

        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `철회한 신청은 대기 한도에서 빠지고 같은 상대에게 바로 다시 신청할 수 있다`() {
        (4L..6L).forEach { fixture.deeper(it) }
        val toReceiver = fixture.commandService.create(requester, body()).response
        fixture.commandService.create(requester, body(receiverMemberId = 4))
        fixture.commandService.create(requester, body(receiverMemberId = 5))
        assertThat(codeOf { fixture.commandService.create(requester, body(receiverMemberId = 6)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-02")

        service.withdraw(requester, CoffeeChatRequestId(toReceiver.requestId))

        val eligibility = fixture.deepers.queryService.getDeeperCard(requester, receiver).requestEligibility
        assertThat(eligibility.requestable).isTrue()
        assertThat(eligibility.reapplyAvailableAt).isNull()
        // 한도가 한 자리 비어 다른 상대에게도, 같은 상대에게도 보낼 수 있다(둘 중 하나만).
        assertThat(fixture.commandService.create(requester, body()).created).isTrue()
        assertThat(codeOf { fixture.commandService.create(requester, body(receiverMemberId = 6)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-409-02")
    }

    // ---------- 알림 내용 ----------

    @Test
    fun `열람 확정 거절 철회 알림에는 이야기와 링크와 장소와 거절 사유가 들어가지 않는다`() {
        val secret = "개인 사정이라 어렵습니다"
        val viewedAndConfirmed = pending()
        service.recordFirstView(receiver, viewedAndConfirmed.requireId())
        service.accept(receiver, viewedAndConfirmed.requireId(), accept())
        val rejected = fixture.existingRequest(requesterId = 3, receiverId = 2)
        service.reject(receiver, rejected.requireId(), reject(CoffeeChatRejectReason.CUSTOM, secret))
        val withdrawn = fixture.existingRequest(requesterId = 1, receiverId = 3)
        service.withdraw(requester, withdrawn.requireId())

        val notifications = fixture.inbox.all()
        assertThat(notifications.map { it.type })
            .containsExactlyInAnyOrder(
                "REQUEST_VIEWED",
                "REQUEST_CONFIRMED",
                "REQUEST_CONFIRMED",
                "REQUEST_REJECTED",
                "REQUEST_WITHDRAWN",
            )
        notifications.forEach { notification ->
            val text = listOf(notification.title, notification.body) + notification.payload.keys + notification.payload.values
            assertThat(text).noneMatch { it.contains(STORY) || it.contains("이야기 나누고") }
            assertThat(text).noneMatch { it.contains("open.kakao") || it.contains("http") || it.contains("://") }
            assertThat(text).noneMatch { it.contains(CoffeeChatRequestTestFixture.PLACE_NAME) }
            assertThat(text).noneMatch { it.contains(secret) || it.contains("CUSTOM") || it.contains("개인 사정") }
            assertThat(notification.payload.keys).containsExactly("counterpartMemberId")
        }
    }

    private fun pending(responseDueAt: Instant = NOW.minusSeconds(60).plus(CoffeeChatRequest.RESPONSE_PERIOD)): CoffeeChatRequest = fixture.existingRequest(requesterId = requester.value, receiverId = receiver.value, responseDueAt = responseDueAt)

    private fun existing(status: CoffeeChatRequestStatus): CoffeeChatRequest = fixture.existingRequest(requesterId = requester.value, receiverId = receiver.value, status = status)

    private fun stored(request: CoffeeChatRequest): CoffeeChatRequest = fixture.requests.get(request.requireId())

    private fun accept(selectedProposedAt: String = MONDAY_19) = CoffeeChatRequestAcceptRequest(selectedProposedAt)

    private fun reject(
        reason: CoffeeChatRejectReason = CoffeeChatRejectReason.SCHEDULE_MISMATCH,
        detail: String? = null,
    ) = CoffeeChatRequestRejectRequest(reason, detail)

    private fun bodyAt(
        first: String,
        second: String,
    ) = body(firstProposedAt = first, secondProposedAt = second)

    /** 두 회원 행을 모두 잠근 직후(신청을 다시 읽기 전)에 [change] 를 한 번 실행한다. */
    private fun whenLocked(change: () -> Unit) {
        var locked = 0
        fixture.members.onLock = {
            if (++locked == 2) change()
        }
    }

    /** 신청이 처음 그대로이고 알림이 하나도 기록되지 않았다. */
    private fun assertUntouched(request: CoffeeChatRequest) {
        val stored = stored(request)
        assertThat(stored.status).isEqualTo(request.status)
        assertThat(stored.statusChangedAt).isEqualTo(request.statusChangedAt)
        assertThat(stored.confirmedStartAt).isNull()
        assertThat(stored.firstViewedAt).isNull()
        assertThat(fixture.requests.rejections).isEmpty()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }

    private companion object {
        const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        const val NOT_RESPONDER = "COFFEE_CHAT_REQUEST-403-01"
        const val EXPIRED = "COFFEE_CHAT_REQUEST-409-07"
        const val PROCESSED = "COFFEE_CHAT_REQUEST-409-08"

        /** 그다음 주 월요일 19:00, 20:00 KST. 시계를 7일 넘게 옮긴 뒤에도 미래인 후보다. */
        const val MONDAY_NEXT_19 = "2027-01-11T19:00:00+09:00"
        const val MONDAY_NEXT_20 = "2027-01-11T20:00:00+09:00"
    }
}
