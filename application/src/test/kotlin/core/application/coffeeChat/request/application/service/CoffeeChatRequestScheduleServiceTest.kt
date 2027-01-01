package core.application.coffeeChat.request.application.service

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberStatus
import core.domain.notification.inbox.enums.InboxNotificationCategory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/**
 * 주기 작업: 만료 전환, 24시간 무응답 안내, 48시간 자동 응답 리마인드, 약속 전날·당일 리마인드.
 * 시각 경계, 한 번만 처리되는지, 뒤늦은 실행에서 무엇을 보내고 무엇을 보내지 않는지를 본다.
 * 실제 잠금·트랜잭션·동시 실행은 MySQL 통합 테스트에서 본다.
 */
class CoffeeChatRequestScheduleServiceTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val service = fixture.scheduleService
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2)

    @Test
    fun `응답 기한이 된 순간부터 만료로 바꾸고 신청한 회원에게 푸시와 함께 알린다`() {
        val request = pending()

        fixture.clock.now = DUE_AT.minus(MICRO)
        assertThat(service.expireOverdue()).isZero()
        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.PENDING)

        fixture.clock.now = DUE_AT.plusSeconds(120)
        assertThat(service.expireOverdue()).isEqualTo(1)

        val expired = stored(request)
        assertThat(expired.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        // 만료된 시점은 작업이 실행된 시각이 아니라 응답 기한이다.
        assertThat(expired.statusChangedAt).isEqualTo(DUE_AT)
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(requester)
        assertThat(notification.type).isEqualTo("REQUEST_EXPIRED")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(notification.occurredAt).isEqualTo(DUE_AT.plusSeconds(120))
        assertThat(notification.pushRequested).isTrue()
        val push = fixture.pushCalls.single()
        assertThat(push.recipientId).isEqualTo(requester)
        assertThat(push.draft.dedupKey).isEqualTo("coffee-chat:request:1:expired")
        assertThat(push.options.sendAt).isNull()
        assertThat(push.options.validUntil).isEqualTo(DUE_AT.plus(Duration.ofHours(24)))
        // 만료는 처리 기록을 따로 남기지 않는다. 바뀐 상태가 곧 기록이다.
        assertThat(fixture.reminders.all()).isEmpty()
        assertThat(fixture.events).containsExactly("lock:1", "lock:2", "findById:1", "expire:1")
    }

    @Test
    fun `정확히 응답 기한인 시각에도 만료로 바꾼다`() {
        val request = pending()
        fixture.clock.now = DUE_AT

        assertThat(service.expireOverdue()).isEqualTo(1)

        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
    }

    @Test
    fun `만료 작업을 다시 실행해도 한 번만 바꾸고 알림도 한 건이다`() {
        pending()
        fixture.clock.now = DUE_AT
        service.expireOverdue()

        fixture.clock.now = DUE_AT.plusSeconds(600)
        assertThat(service.expireOverdue()).isZero()

        assertThat(fixture.notificationCalls).hasSize(1)
        assertThat(fixture.pushCalls).hasSize(1)
    }

    @Test
    fun `만료로 바꾼 뒤에도 재신청 가능 시각은 응답 기한에서 7일 뒤 그대로다`() {
        val request = pending()
        fixture.clock.now = DUE_AT.plusSeconds(3600)
        val before = fixture.queryService.getDetail(requester, request.requireId())

        service.expireOverdue()

        val after = fixture.queryService.getDetail(requester, request.requireId())
        assertThat(before.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(after.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(before.reapplyAvailableAt).isEqualTo(DUE_AT.plus(Duration.ofDays(7)))
        assertThat(after.reapplyAvailableAt).isEqualTo(before.reapplyAvailableAt)
    }

    @Test
    fun `잠금을 기다리는 동안 수락 거절 철회가 끝났으면 만료로 덮지 않는다`() {
        listOf(CoffeeChatRequestStatus.CONFIRMED, CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestStatus.WITHDRAWN).forEach { status ->
            val request = fixture.existingRequest(1, 2, requestedAt = NOW)
            fixture.clock.now = DUE_AT
            whenLocked { fixture.requests.changeStatus(request.requireId(), status, DUE_AT.minusSeconds(1)) }

            assertThat(service.expireOverdue()).describedAs("$status").isZero()

            assertThat(stored(request).status).isEqualTo(status)
            assertThat(stored(request).statusChangedAt).isEqualTo(DUE_AT.minusSeconds(1))
        }
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).noneMatch { it.startsWith("expire:") }
    }

    @Test
    fun `조건부 갱신이 바꾸지 못했으면 만료 알림을 남기지 않는다`() {
        val request = pending()
        fixture.clock.now = DUE_AT
        val candidate = CoffeeChatReminderCandidate(request.requireId(), requester, receiver)
        // 신청을 다시 읽은 뒤 갱신 직전에 상태가 바뀐 상황: 처리기는 대기로 읽었지만 갱신은 0건이다.
        fixture.reminders.beforeExpire = {
            fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.WITHDRAWN, DUE_AT.minusSeconds(1))
        }

        assertThat(fixture.scheduleProcessor.expire(candidate)).isFalse()

        assertThat(fixture.events).contains("expire:1")
        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.pushCalls).isEmpty()
    }

    @Test
    fun `후보로 읽은 뒤 신청이 지워졌으면 아무것도 하지 않는다`() {
        val request = pending()
        fixture.clock.now = DUE_AT
        whenLocked { fixture.requests.delete(request.requireId()) }

        assertThat(service.expireOverdue()).isZero()
        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `당사자가 탈퇴했어도 만료로 바꾼다`() {
        val request = pending()
        fixture.memberRow(1, status = MemberStatus.WITHDRAWN, deletedAt = NOW)
        fixture.memberRow(2, status = MemberStatus.WITHDRAWN, deletedAt = NOW)
        fixture.clock.now = DUE_AT

        assertThat(service.expireOverdue()).isEqualTo(1)

        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
    }

    @Test
    fun `후보를 묶음 크기대로 나눠 끝까지 읽고 실패한 신청은 건너뛴다`() {
        repeat(250) { index -> fixture.existingRequest(1, if (index == 120) 3 else 2, requestedAt = NOW) }
        fixture.memberRow(3)
        fixture.clock.now = DUE_AT
        // 회원 3 이 낀 신청(121번째)은 잠금에서 실패한다.
        fixture.members.onLock = { lockedId -> if (lockedId == 3L) error("잠금 대기 시간 초과를 흉내 냅니다") }

        assertThat(service.expireOverdue()).isEqualTo(249)

        assertThat(fixture.reminders.candidatePages).containsExactly(100, 100, 50)
        assertThat(fixture.requests.all().count { it.status == CoffeeChatRequestStatus.EXPIRED }).isEqualTo(249)
        assertThat(fixture.requests.get(CoffeeChatRequestId(121)).status)
            .isEqualTo(CoffeeChatRequestStatus.PENDING)

        // 실패한 신청은 다음 실행에서 다시 대상이 된다.
        fixture.members.onLock = {}
        assertThat(service.expireOverdue()).isEqualTo(1)
    }

    @Test
    fun `묶음 중간에 시간 상한에 닿으면 처리 중이던 신청까지만 끝내고 남은 신청은 다음 실행에서 빠짐없이 한 번씩 처리한다`() {
        repeat(150) { fixture.existingRequest(1, 2, requestedAt = NOW) }
        fixture.clock.now = DUE_AT
        // 세 번째 신청을 처리하는 도중(회원 행을 잠근 직후)에 시작한 지 30초가 된다.
        advanceClockAtLock(5, CoffeeChatRequestScheduleService.TIME_BUDGET)

        assertThat(service.expireOverdue()).isEqualTo(3)

        // 처리 중이던 세 번째 신청은 끝까지 처리되고, 같은 묶음의 네 번째부터는 시작하지 않는다.
        assertThat(fixture.reminders.candidatePages).containsExactly(100)
        assertThat(expiredIds()).containsExactlyElementsOf(1L..3L)
        assertThat(fixture.events.filter { it.startsWith("lock:") }).hasSize(6)
        assertThat(fixture.notificationCalls).hasSize(3)

        // 건너뛴 신청은 상태가 그대로라 다음 실행에서 다시 읽힌다. 이미 처리한 신청은 다시 읽히지 않는다.
        fixture.members.onLock = {}
        fixture.reminders.candidatePages.clear()
        assertThat(service.expireOverdue()).isEqualTo(147)

        assertThat(fixture.reminders.candidatePages).containsExactly(100, 47)
        assertThat(expiredIds()).containsExactlyElementsOf(1L..150L)
        assertThat(fixture.notificationCalls.map { it.second.dedupKey })
            .containsExactlyElementsOf((1L..150L).map { "coffee-chat:request:$it:expired" })
        assertThat(service.expireOverdue()).isZero()
    }

    @Test
    fun `후보를 읽는 동안 시간 상한이 지나면 읽어 온 신청을 하나도 시작하지 않고 다음 실행에서 처리한다`() {
        repeat(3) { fixture.existingRequest(1, 2, requestedAt = NOW) }
        fixture.clock.now = DUE_AT
        fixture.reminders.beforeFindExpiryCandidates = {
            fixture.clock.now = fixture.clock.now.plus(CoffeeChatRequestScheduleService.TIME_BUDGET)
        }

        assertThat(service.expireOverdue()).isZero()

        assertThat(fixture.reminders.candidatePages).containsExactly(3)
        assertThat(expiredIds()).isEmpty()
        assertThat(fixture.events).isEmpty()
        assertThat(fixture.notificationCalls).isEmpty()

        fixture.reminders.beforeFindExpiryCandidates = {}
        assertThat(service.expireOverdue()).isEqualTo(3)
        assertThat(expiredIds()).containsExactly(1L, 2L, 3L)
        assertThat(fixture.notificationCalls).hasSize(3)
    }

    @Test
    fun `묶음의 마지막 신청을 처리하다 시간 상한에 닿아 다음 묶음을 읽지 못해도 멈췄다는 경고를 남긴다`() {
        repeat(101) { fixture.existingRequest(1, 2, requestedAt = NOW) }
        fixture.clock.now = DUE_AT
        // 100번째 신청의 두 회원 행을 잠근 직후에 30초가 된다.
        advanceClockAtLock(200, CoffeeChatRequestScheduleService.TIME_BUDGET)

        val stopped = warnings { assertThat(service.expireOverdue()).isEqualTo(100) }

        assertThat(fixture.reminders.candidatePages).containsExactly(100)
        assertThat(stopped).singleElement().asString().contains("stopped by time budget", "job=expire", "processed=100")

        // 남은 한 건은 다음 실행에서 처리하고, 상한에 닿지 않고 끝나면 경고가 없다.
        fixture.members.onLock = {}
        assertThat(warnings { assertThat(service.expireOverdue()).isEqualTo(1) }).isEmpty()
    }

    @Test
    fun `만남 리마인드도 묶음을 다 처리한 뒤 시간 상한 때문에 다음 묶음을 읽지 못하면 경고를 남긴다`() {
        repeat(101) { confirmed() }
        fixture.clock.now = EVE_AT
        advanceClockAtLock(200, CoffeeChatRequestScheduleService.TIME_BUDGET)

        val stopped = warnings { assertThat(service.remindMeeting()).isEqualTo(100) }

        assertThat(fixture.reminders.candidatePages).containsExactly(100)
        assertThat(stopped).singleElement().asString().contains("job=meeting-reminder", "processed=100")

        fixture.members.onLock = {}
        assertThat(warnings { assertThat(service.remindMeeting()).isEqualTo(1) }).isEmpty()
    }

    @Test
    fun `시간 상한에 닿기 직전까지는 다음 신청을 시작하고 정확히 닿은 순간부터 시작하지 않는다`() {
        repeat(3) { fixture.existingRequest(1, 2, requestedAt = NOW) }
        fixture.clock.now = DUE_AT
        var locks = 0
        fixture.members.onLock = {
            locks++
            // 첫 신청 처리 중에 30초 직전까지, 두 번째 신청 처리 중에 정확히 30초까지 흐른다.
            if (locks == 1) fixture.clock.now = DUE_AT.plus(CoffeeChatRequestScheduleService.TIME_BUDGET).minus(MICRO)
            if (locks == 3) fixture.clock.now = DUE_AT.plus(CoffeeChatRequestScheduleService.TIME_BUDGET)
        }

        assertThat(service.expireOverdue()).isEqualTo(2)

        assertThat(expiredIds()).containsExactly(1L, 2L)
    }

    @Test
    fun `무응답 안내와 응답 리마인드도 시간 상한에 닿으면 남은 신청을 시작하지 않고 다음 실행에서 한 번씩 남긴다`() {
        repeat(3) { fixture.existingRequest(1, 2, requestedAt = NOW) }
        fixture.clock.now = hours(48)
        advanceClockAtLock(1, CoffeeChatRequestScheduleService.TIME_BUDGET)
        assertThat(service.noticeNoResponse()).isEqualTo(1)
        advanceClockAtLock(3, CoffeeChatRequestScheduleService.TIME_BUDGET)
        assertThat(service.remindResponse()).isEqualTo(2)

        assertThat(fixture.reminders.all().map { "${it.requestId.value} ${it.kind}" }).containsExactly(
            "1 NO_RESPONSE_NOTICE",
            "1 RESPONSE_REMINDER",
            "2 RESPONSE_REMINDER",
        )
        assertThat(fixture.pushCalls).hasSize(2)

        fixture.members.onLock = {}
        assertThat(service.noticeNoResponse()).isEqualTo(2)
        assertThat(service.remindResponse()).isEqualTo(1)

        assertThat(fixture.reminders.all().map { "${it.requestId.value} ${it.kind}" }).containsExactlyInAnyOrder(
            "1 NO_RESPONSE_NOTICE",
            "2 NO_RESPONSE_NOTICE",
            "3 NO_RESPONSE_NOTICE",
            "1 RESPONSE_REMINDER",
            "2 RESPONSE_REMINDER",
            "3 RESPONSE_REMINDER",
        )
        assertThat(fixture.notificationCalls.map { it.second.dedupKey }).doesNotHaveDuplicates().hasSize(6)
        assertThat(fixture.pushCalls.map { it.draft.dedupKey }).doesNotHaveDuplicates().hasSize(3)
        assertThat(service.noticeNoResponse() + service.remindResponse()).isZero()
    }

    @Test
    fun `신청 후 정확히 24시간이 되면 신청한 회원에게 알림함으로만 한 번 안내한다`() {
        val request = pending()

        fixture.clock.now = hours(24).minus(MICRO)
        assertThat(service.noticeNoResponse()).isZero()

        fixture.clock.now = hours(24)
        assertThat(service.noticeNoResponse()).isEqualTo(1)
        assertThat(service.noticeNoResponse()).isZero()
        fixture.clock.now = hours(30)
        assertThat(service.noticeNoResponse()).isZero()

        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(requester)
        assertThat(notification.type).isEqualTo("REQUEST_NO_RESPONSE")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.SENT)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.notificationCalls.single().second.dedupKey).isEqualTo("coffee-chat:request:1:round:1:no-response")
        val record = fixture.reminders.all().single()
        assertThat(record.kind).isEqualTo(CoffeeChatReminderKind.NO_RESPONSE_NOTICE)
        assertThat(record.processedAt).isEqualTo(hours(24))
        assertThat(stored(request).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `신청 후 정확히 48시간이 되면 응답할 회원에게 푸시와 함께 한 번 리마인드한다`() {
        pending()

        fixture.clock.now = hours(48).minus(MICRO)
        assertThat(service.remindResponse()).isZero()

        fixture.clock.now = hours(48)
        assertThat(service.remindResponse()).isEqualTo(1)
        assertThat(service.remindResponse()).isZero()
        fixture.clock.now = hours(100)
        assertThat(service.remindResponse()).isZero()

        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId).isEqualTo(receiver)
        assertThat(notification.type).isEqualTo("REQUEST_RESPONSE_REMINDER")
        assertThat(notification.category).isEqualTo(InboxNotificationCategory.REMINDER)
        assertThat(notification.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        assertThat(notification.pushRequested).isTrue()
        val push = fixture.pushCalls.single()
        assertThat(push.recipientId).isEqualTo(receiver)
        assertThat(push.draft.dedupKey).isEqualTo("coffee-chat:request:1:round:1:response-reminder")
        assertThat(push.options.sendAt).isNull()
        assertThat(push.options.validUntil).isEqualTo(DUE_AT)
        assertThat(fixture.reminders.all().single().kind).isEqualTo(CoffeeChatReminderKind.RESPONSE_REMINDER)
    }

    @Test
    fun `받은 회원이 신청을 열어 봤어도 응답이 없으면 리마인드한다`() {
        fixture.existingRequest(1, 2, requestedAt = NOW, firstViewedAt = hours(1))
        fixture.clock.now = hours(48)

        assertThat(service.remindResponse()).isEqualTo(1)
    }

    @Test
    fun `직접 찌른 뒤 24시간 동안은 자동 리마인드를 보내지 않고 그 뒤에 한 번 보낸다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        fixture.nudgeService.nudge(requester, request.requireId())
        fixture.pushCalls.clear()

        assertThat(service.remindResponse()).isZero()
        fixture.clock.now = hours(72).minus(MICRO)
        assertThat(service.remindResponse()).isZero()
        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.reminders.all().map { it.kind }).containsExactly(CoffeeChatReminderKind.NUDGE)

        fixture.clock.now = hours(72)
        assertThat(service.remindResponse()).isEqualTo(1)
        assertThat(service.remindResponse()).isZero()

        assertThat(fixture.pushCalls.single().draft.type).isEqualTo("REQUEST_RESPONSE_REMINDER")
        assertThat(fixture.inbox.all().map { it.type }).containsExactlyInAnyOrder("REQUEST_NUDGED", "REQUEST_RESPONSE_REMINDER")
    }

    @Test
    fun `후보로 읽은 뒤 잠금을 기다리는 동안 찔렀으면 자동 리마인드를 보내지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        // 후보 조회 뒤, 처리기가 회원 행을 잠그기 전에 콕 찌르기가 먼저 끝난 상황이다.
        whenLocked { fixture.reminders.put(request.requireId(), CoffeeChatReminderKind.NUDGE, hours(48)) }

        assertThat(service.remindResponse()).isZero()

        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.reminders.all().map { it.kind }).containsExactly(CoffeeChatReminderKind.NUDGE)
    }

    @Test
    fun `자동 리마인드가 나간 뒤에도 직접 찌를 수 있고 푸시는 다시 나가지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        service.remindResponse()

        fixture.nudgeService.nudge(requester, request.requireId())

        assertThat(fixture.pushCalls).hasSize(1)
        assertThat(fixture.inbox.all().map { it.type }).containsExactlyInAnyOrder("REQUEST_RESPONSE_REMINDER", "REQUEST_NUDGED")
    }

    @Test
    fun `응답이 끝났거나 기한이 지난 신청에는 안내도 리마인드도 보내지 않는다`() {
        listOf(
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.WITHDRAWN,
            CoffeeChatRequestStatus.EXPIRED,
        ).forEach { fixture.existingRequest(1, 2, status = it, requestedAt = NOW) }
        val overdue = fixture.existingRequest(1, 2, requestedAt = NOW, responseDueAt = hours(60))
        fixture.clock.now = hours(60)

        assertThat(service.noticeNoResponse()).isZero()
        assertThat(service.remindResponse()).isZero()

        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.reminders.all()).isEmpty()
        assertThat(stored(overdue).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `잠금을 기다리는 동안 응답이 끝났으면 안내와 리마인드를 남기지 않는다`() {
        val request = pending()
        fixture.clock.now = hours(48)
        whenLocked { fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.CONFIRMED, hours(48)) }
        assertThat(service.remindResponse()).isZero()

        val other = fixture.existingRequest(1, 2, requestedAt = NOW)
        whenLocked { fixture.requests.changeStatus(other.requireId(), CoffeeChatRequestStatus.WITHDRAWN, hours(48)) }
        assertThat(service.noticeNoResponse()).isZero()

        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.reminders.all()).isEmpty()
    }

    @Test
    fun `서버가 멈췄다 켜지면 아직 응답이 없는 신청의 안내와 리마인드를 뒤늦게 한 번씩 보낸다`() {
        pending()
        fixture.clock.now = hours(100)

        assertThat(service.noticeNoResponse()).isEqualTo(1)
        assertThat(service.remindResponse()).isEqualTo(1)
        assertThat(service.noticeNoResponse()).isZero()
        assertThat(service.remindResponse()).isZero()

        assertThat(fixture.inbox.all().map { it.recipientId to it.type })
            .containsExactlyInAnyOrder(requester to "REQUEST_NO_RESPONSE", receiver to "REQUEST_RESPONSE_REMINDER")
    }

    @Test
    fun `약속 전날 20시 KST 가 되면 두 당사자에게 푸시와 함께 한 번 리마인드한다`() {
        confirmed()

        fixture.clock.now = EVE_AT.minus(MICRO)
        assertThat(service.remindMeeting()).isZero()

        fixture.clock.now = EVE_AT
        assertThat(service.remindMeeting()).isEqualTo(1)
        assertThat(service.remindMeeting()).isZero()
        fixture.clock.now = EVE_AT.plusSeconds(3600)
        assertThat(service.remindMeeting()).isZero()

        val notifications = fixture.inbox.all()
        assertThat(notifications.map { it.recipientId }).containsExactlyInAnyOrder(requester, receiver)
        notifications.forEach {
            assertThat(it.type).isEqualTo("MEETING_EVE_REMINDER")
            assertThat(it.category).isEqualTo(InboxNotificationCategory.REMINDER)
            assertThat(it.pushRequested).isTrue()
            assertThat(it.occurredAt).isEqualTo(EVE_AT)
        }
        assertThat(notifications.single { it.recipientId == requester }.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "2"))
        assertThat(notifications.single { it.recipientId == receiver }.payload).containsExactlyEntriesOf(mapOf("counterpartMemberId" to "1"))
        assertThat(fixture.pushCalls.map { it.recipientId }).containsExactly(requester, receiver)
        fixture.pushCalls.forEach {
            assertThat(it.draft.dedupKey).isEqualTo("coffee-chat:request:1:round:1:meeting-eve")
            assertThat(it.options.sendAt).isNull()
            // 약속 날짜(KST)가 시작되는 0시
            assertThat(it.options.validUntil).isEqualTo(Instant.parse("2027-01-03T15:00:00Z"))
        }
        assertThat(fixture.reminders.all().single().kind).isEqualTo(CoffeeChatReminderKind.MEETING_EVE)
    }

    @Test
    fun `약속 2시간 전이 되면 두 당사자에게 푸시와 함께 한 번 리마인드하고 약속이 시작되면 보내지 않는다`() {
        confirmed()
        fixture.clock.now = EVE_AT
        service.remindMeeting()
        fixture.pushCalls.clear()

        fixture.clock.now = DAY_AT.minus(MICRO)
        assertThat(service.remindMeeting()).isZero()

        fixture.clock.now = DAY_AT
        assertThat(service.remindMeeting()).isEqualTo(1)
        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.pushCalls.map { it.recipientId }).containsExactly(requester, receiver)
        fixture.pushCalls.forEach {
            assertThat(it.draft.type).isEqualTo("MEETING_DAY_REMINDER")
            assertThat(it.draft.dedupKey).isEqualTo("coffee-chat:request:1:round:1:meeting-day")
            assertThat(it.options.validUntil).isEqualTo(START_AT)
        }
        assertThat(fixture.reminders.all().map { it.kind })
            .containsExactly(CoffeeChatReminderKind.MEETING_EVE, CoffeeChatReminderKind.MEETING_DAY)
    }

    @Test
    fun `서버가 멈춰 있다가 약속 당일에 켜지면 전날 리마인드는 버리고 당일 리마인드만 보낸다`() {
        confirmed()

        // 약속 날짜가 시작된 뒤, 2시간 전이 되기 전: 전날 리마인드는 의미가 없고 당일 리마인드는 아직이다.
        fixture.clock.now = Instant.parse("2027-01-03T15:00:00Z")
        assertThat(service.remindMeeting()).isZero()

        fixture.clock.now = DAY_AT.plusSeconds(1800)
        assertThat(service.remindMeeting()).isEqualTo(1)
        assertThat(fixture.inbox.all().map { it.type }.distinct()).containsExactly("MEETING_DAY_REMINDER")

        // 약속이 시작된 뒤에는 아무것도 보내지 않는다.
        fixture.clock.now = START_AT
        assertThat(service.remindMeeting()).isZero()
    }

    @Test
    fun `당일 리마인드는 제때 보내든 늦게 보내든 남은 시간 대신 약속 일시를 KST 로 적고 한 번만 보낸다`() {
        val sendAts =
            mapOf(
                "정확히 2시간 전" to DAY_AT,
                "30분 지연" to DAY_AT.plus(Duration.ofMinutes(30)),
                "약속 10분 전 복구" to START_AT.minus(Duration.ofMinutes(10)),
                "약속 시작 직전" to START_AT.minus(MICRO),
            )
        sendAts.forEach { (description, sendAt) ->
            val request = confirmed()
            fixture.clock.now = sendAt

            assertThat(service.remindMeeting()).describedAs(description).isEqualTo(1)
            assertThat(service.remindMeeting()).describedAs(description).isZero()

            assertDayReminder(request, "1월 4일 오후 7시에 커피챗이 예정되어 있어요.")
        }
    }

    @Test
    fun `당일 리마인드의 약속 일시는 날짜가 바뀌는 경계에서도 약속 날짜를 따르고 분이 있으면 분까지 적는다`() {
        val cases =
            mapOf(
                "2027-01-04T23:30:00+09:00" to "1월 4일 오후 11시 30분",
                // 보내는 날은 1월 4일이고 약속은 1월 5일 0시, 0시 30분이다.
                "2027-01-05T00:00:00+09:00" to "1월 5일 오전 12시",
                "2027-01-05T00:30:00+09:00" to "1월 5일 오전 12시 30분",
                "2027-01-05T09:00:00+09:00" to "1월 5일 오전 9시",
                "2027-01-05T12:00:00+09:00" to "1월 5일 오후 12시",
                // UTC 로는 2월 28일이다.
                "2027-03-01T01:00:00+09:00" to "3월 1일 오전 1시",
            )
        cases.forEach { (startAt, text) ->
            val start = OffsetDateTime.parse(startAt).toInstant()
            val request = confirmed(startAt = start)
            fixture.clock.now = start.minus(Duration.ofHours(2))

            assertThat(service.remindMeeting()).describedAs(startAt).isEqualTo(1)

            assertDayReminder(request, "${text}에 커피챗이 예정되어 있어요.")
        }
    }

    @Test
    fun `약속이 이미 시작됐으면 놓친 리마인드를 보내지 않는다`() {
        confirmed()
        fixture.clock.now = START_AT

        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.reminders.all()).isEmpty()
    }

    @Test
    fun `확정한 시각에 이미 지난 리마인드는 보내지 않는다`() {
        // 전날 20시 뒤에 확정: 전날 리마인드는 없고 당일 리마인드만 있다.
        confirmed(confirmedAt = EVE_AT.plusSeconds(60))
        fixture.clock.now = EVE_AT.plusSeconds(120)
        assertThat(service.remindMeeting()).isZero()
        fixture.clock.now = DAY_AT
        assertThat(service.remindMeeting()).isEqualTo(1)
        assertThat(fixture.inbox.all().map { it.type }.distinct()).containsExactly("MEETING_DAY_REMINDER")
    }

    @Test
    fun `약속 2시간 전보다 늦게 확정했으면 만남 리마인드가 없다`() {
        confirmed(confirmedAt = DAY_AT.plusSeconds(60))
        fixture.clock.now = DAY_AT.plusSeconds(120)

        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.notificationCalls).isEmpty()
    }

    @Test
    fun `만남 리마인드도 묶음 중간에 시간 상한에 닿으면 남은 약속을 시작하지 않고 다음 실행에서 한 번씩 남긴다`() {
        repeat(3) { confirmed() }
        fixture.clock.now = EVE_AT
        // 첫 약속을 처리하는 도중에 시작한 지 30초가 된다.
        advanceClockAtLock(1, CoffeeChatRequestScheduleService.TIME_BUDGET)

        assertThat(service.remindMeeting()).isEqualTo(1)

        assertThat(fixture.reminders.all().map { "${it.requestId.value} ${it.kind}" }).containsExactly("1 MEETING_EVE")
        assertThat(fixture.events.filter { it.startsWith("lock:") }).hasSize(2)
        assertThat(fixture.pushCalls).hasSize(2)

        fixture.members.onLock = {}
        assertThat(service.remindMeeting()).isEqualTo(2)

        assertThat(fixture.reminders.all().map { "${it.requestId.value} ${it.kind}" })
            .containsExactly("1 MEETING_EVE", "2 MEETING_EVE", "3 MEETING_EVE")
        // 약속마다 두 당사자에게 한 건씩이다.
        assertThat(fixture.pushCalls.map { "${it.recipientId.value} ${it.draft.dedupKey}" }).doesNotHaveDuplicates().hasSize(6)
        assertThat(service.remindMeeting()).isZero()
    }

    @Test
    fun `만남 리마인드 후보를 읽는 동안 시간 상한이 지나면 읽어 온 약속을 하나도 시작하지 않는다`() {
        repeat(2) { confirmed() }
        fixture.clock.now = EVE_AT
        fixture.reminders.beforeFindMeetingCandidates = {
            fixture.clock.now = fixture.clock.now.plus(CoffeeChatRequestScheduleService.TIME_BUDGET)
        }

        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.reminders.candidatePages).containsExactly(2)
        assertThat(fixture.events).isEmpty()
        assertThat(fixture.reminders.all()).isEmpty()

        fixture.reminders.beforeFindMeetingCandidates = {}
        assertThat(service.remindMeeting()).isEqualTo(2)
        assertThat(fixture.reminders.all()).hasSize(2)
    }

    @Test
    fun `보낼 리마인드가 없는 약속은 회원 행을 잠그지 않는다`() {
        confirmed()
        fixture.clock.now = EVE_AT.minusSeconds(3600)

        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.events).noneMatch { it.startsWith("lock:") }
    }

    @Test
    fun `잠금을 기다리는 동안 확정 상태가 아니게 됐으면 만남 리마인드를 남기지 않는다`() {
        val request = confirmed()
        fixture.clock.now = EVE_AT
        // 약속 시각은 남아 있고 상태만 바뀐 경우다(예: 확정 취소). 상태가 바뀐 시각이 리마인드 시각보다 앞이라
        // 확정 시각 비교로는 걸러지지 않고, 확정 상태 재확인만 이 알림을 막는다.
        whenLocked {
            fixture.requests.changeStatus(request.requireId(), CoffeeChatRequestStatus.WITHDRAWN, EVE_AT.minusSeconds(1))
        }

        assertThat(service.remindMeeting()).isZero()

        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.reminders.all()).isEmpty()
    }

    @Test
    fun `확정되지 않은 신청과 먼 약속에는 만남 리마인드가 없다`() {
        pending()
        fixture.existingRequest(1, 2, status = CoffeeChatRequestStatus.REJECTED, requestedAt = NOW)
        // 2027-01-11(월) 19:00 KST 약속. 2027-01-03 20:00 KST 는 이 약속의 전날이 아니다.
        fixture.existingRequest(
            1,
            2,
            status = CoffeeChatRequestStatus.CONFIRMED,
            requestedAt = NOW,
            confirmedStartAt = START_AT.plus(Duration.ofDays(7)),
        )
        fixture.clock.now = EVE_AT

        assertThat(service.remindMeeting()).isZero()
    }

    @Test
    fun `처리 기록이 이미 있으면 후보로 넘어와도 알림과 푸시를 다시 남기지 않는다`() {
        val waiting = fixture.existingRequest(requesterId = 1, receiverId = 2, requestedAt = hours(-48))
        val meeting = confirmed()
        val waitingCandidate = CoffeeChatReminderCandidate(waiting.requireId(), requester, receiver)
        val meetingCandidate = CoffeeChatReminderCandidate(meeting.requireId(), requester, receiver)
        // 다른 실행이 방금 처리를 끝냈다. 후보는 그 전에 읽혔다.
        fixture.reminders.put(waiting.requireId(), CoffeeChatReminderKind.NO_RESPONSE_NOTICE, NOW)
        fixture.reminders.put(waiting.requireId(), CoffeeChatReminderKind.RESPONSE_REMINDER, NOW)
        fixture.reminders.put(meeting.requireId(), CoffeeChatReminderKind.MEETING_EVE, EVE_AT)
        fixture.reminders.put(meeting.requireId(), CoffeeChatReminderKind.MEETING_DAY, DAY_AT)
        val processor = fixture.scheduleProcessor

        assertThat(processor.noticeNoResponse(waitingCandidate)).isFalse()
        assertThat(processor.remindResponse(waitingCandidate)).isFalse()
        fixture.clock.now = EVE_AT
        assertThat(processor.remindMeeting(meetingCandidate, CoffeeChatReminderKind.MEETING_EVE)).isFalse()
        fixture.clock.now = DAY_AT
        assertThat(processor.remindMeeting(meetingCandidate, CoffeeChatReminderKind.MEETING_DAY)).isFalse()

        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.pushCalls).isEmpty()
        assertThat(fixture.reminders.all()).hasSize(4)
    }

    @Test
    fun `만남 리마인드가 아닌 종류로 부르면 예외다`() {
        val request = confirmed()
        val candidate = CoffeeChatReminderCandidate(request.requireId(), requester, receiver)

        assertThatThrownBy { fixture.scheduleProcessor.remindMeeting(candidate, CoffeeChatReminderKind.NUDGE) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun pending(): CoffeeChatRequest = fixture.existingRequest(requesterId = 1, receiverId = 2, requestedAt = NOW)

    /** 2027-01-04(월) 19:00 KST 약속. 기본은 신청한 날([NOW]) 확정했다. */
    private fun confirmed(
        confirmedAt: Instant = NOW,
        startAt: Instant = START_AT,
    ): CoffeeChatRequest =
        fixture.existingRequest(
            requesterId = 1,
            receiverId = 2,
            status = CoffeeChatRequestStatus.CONFIRMED,
            requestedAt = NOW.minusSeconds(3600),
            statusChangedAt = confirmedAt,
            firstProposedAt = startAt,
        )

    /** [request] 의 두 당사자에게 당일 리마인드가 한 건씩만 있고, 알림함과 OS 푸시의 문구가 같은지 본다. */
    private fun assertDayReminder(
        request: CoffeeChatRequest,
        body: String,
    ) {
        val dedupKey = "coffee-chat:request:${request.requireId().value}:round:1:meeting-day"
        val inbox = fixture.inbox.all().filter { it.type == "MEETING_DAY_REMINDER" && it.target.id == request.requireId().value }
        assertThat(inbox.map { it.recipientId }).containsExactlyInAnyOrder(requester, receiver)
        assertThat(inbox.map { it.title to it.body }.distinct()).containsExactly("커피챗 약속을 확인해 주세요" to body)
        val pushes = fixture.pushCalls.filter { it.draft.dedupKey == dedupKey }
        assertThat(pushes.map { it.recipientId }).containsExactlyInAnyOrder(requester, receiver)
        assertThat(pushes.map { it.draft.title to it.draft.body }.distinct()).containsExactly("커피챗 약속을 확인해 주세요" to body)
    }

    private fun stored(request: CoffeeChatRequest): CoffeeChatRequest = fixture.requests.get(request.requireId())

    private fun hours(hours: Long): Instant = NOW.plus(Duration.ofHours(hours))

    private fun expiredIds(): List<Long> =
        fixture.requests
            .all()
            .filter { it.status == CoffeeChatRequestStatus.EXPIRED }
            .map { it.requireId().value }
            .sorted()

    /** 지금부터 [lockNo] 번째 회원 행 잠금(신청 한 건에 두 번)을 얻은 직후에 시계를 [elapsed] 만큼 한 번 앞으로 돌린다. */
    private fun advanceClockAtLock(
        lockNo: Int,
        elapsed: Duration,
    ) {
        var locks = 0
        fixture.members.onLock = {
            if (++locks == lockNo) fixture.clock.now = fixture.clock.now.plus(elapsed)
        }
    }

    /** [action] 을 실행하는 동안 주기 작업이 남긴 WARN 이상 로그의 문구. */
    private fun warnings(action: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(CoffeeChatRequestScheduleService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            action()
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.filter { it.level.isGreaterOrEqual(Level.WARN) }.map { it.formattedMessage }
    }

    /** 두 회원 행을 모두 잠근 직후(신청을 다시 읽기 전)에 [change] 를 한 번 실행한다. */
    private fun whenLocked(change: () -> Unit) {
        var locked = 0
        fixture.members.onLock = {
            if (++locked == 2) change()
        }
    }

    private companion object {
        val DUE_AT: Instant = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        val MICRO: Duration = Duration.of(1, ChronoUnit.MICROS)
        val START_AT: Instant = FIRST_PROPOSED_AT

        /** 2027-01-03(일) 20:00 KST */
        val EVE_AT: Instant = Instant.parse("2027-01-03T11:00:00Z")

        /** 2027-01-04(월) 17:00 KST */
        val DAY_AT: Instant = Instant.parse("2027-01-04T08:00:00Z")
    }
}
