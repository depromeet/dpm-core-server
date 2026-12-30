package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.support.CoffeeChatMyRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.PREVIOUS_COHORT
import core.application.support.CoffeeChatRequestTestFixture.Companion.SECOND_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatMyRequestQueryServiceTest {
    private val fixture = CoffeeChatMyRequestTestFixture()
    private val service = fixture.service
    private val me = fixture.requests.deeper(1)
    private val other = fixture.requests.deeper(2, part = MemberPart.DESIGN)
    private val third = fixture.requests.deeper(3, part = MemberPart.WEB)

    // 커서가 앞으로 나아가지 않는 결함이 있어도 순회가 끝나도록 읽는 페이지 수를 제한한다.
    private val maxPages = 20

    init {
        // 파트가 없는 회원
        fixture.requests.deeper(4, part = null)
    }

    // ── 예정된 약속 ──────────────────────────────────────────────────────────────

    @Test
    fun `예정된 약속은 보낸 것과 받은 것을 시작 시각이 이른 순으로 주고 오픈채팅 링크를 담는다`() {
        val later = confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofDays(3)))
        val sooner = confirmed(requesterId = 3, receiverId = 1, startAt = NOW.plus(Duration.ofDays(1)))

        val response = upcomingAppointments()

        assertThat(response.totalCount).isEqualTo(2)
        assertThat(response.appointments.map { it.requestId }).containsExactly(sooner.idValue(), later.idValue())
        val received = response.appointments[0]
        assertThat(received.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(received.confirmedStartAt).isEqualTo(NOW.plus(Duration.ofDays(1)))
        assertThat(received.counterpart.memberId).isEqualTo(3L)
        assertThat(received.counterpart.name).isEqualTo("디퍼3")
        assertThat(received.counterpart.part).isEqualTo(MemberPart.WEB)
        assertThat(received.place.name).isEqualTo(PLACE_NAME)
        assertThat(received.place.address).isEqualTo(PLACE_ADDRESS)
        assertThat(received.place.naverMapUrl).isEqualTo(PLACE_MAP_URL)
        assertThat(received.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        val sent = response.appointments[1]
        assertThat(sent.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(sent.counterpart.memberId).isEqualTo(2L)
        assertThat(sent.counterpart.part).isEqualTo(MemberPart.DESIGN)
        assertThat(sent.openChatUrl).isEqualTo(OPEN_CHAT_URL)
    }

    @Test
    fun `약속 시작 시각이 된 순간 예정된 약속에서 빠지고 만남 기록으로 넘어간다`() {
        val startAt = NOW.plus(Duration.ofHours(2))
        val appointment = confirmed(requesterId = 1, receiverId = 2, startAt = startAt)

        fixture.clock.now = startAt.minusNanos(1_000)
        assertThat(upcomingAppointments().appointments.map { it.requestId }).containsExactly(appointment.idValue())
        assertThat(pastAppointments().metCount).isZero()
        assertThat(pastAppointments().appointments).isEmpty()

        fixture.clock.now = startAt
        assertThat(upcomingAppointments().totalCount).isZero()
        assertThat(upcomingAppointments().appointments).isEmpty()
        assertThat(pastAppointments().metCount).isEqualTo(1)
        assertThat(pastAppointments().appointments.map { it.requestId }).containsExactly(appointment.idValue())
    }

    @Test
    fun `확정되지 않은 신청과 다른 회원끼리의 약속은 예정된 약속에 나오지 않는다`() {
        pending(requesterId = 1, receiverId = 2)
        closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 3)
        closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 1, receiverId = 4)
        confirmed(requesterId = 2, receiverId = 3, startAt = NOW.plus(Duration.ofDays(1)))

        val response = upcomingAppointments()

        assertThat(response.totalCount).isZero()
        assertThat(response.appointments).isEmpty()
    }

    @Test
    fun `상대가 탈퇴했거나 파트가 없어도 약속은 목록에 남는다`() {
        fixture.requests.memberRow(5, status = MemberStatus.WITHDRAWN, deletedAt = NOW.minusSeconds(60), part = MemberPart.IOS)
        val withdrawn = confirmed(requesterId = 5, receiverId = 1, startAt = NOW.plus(Duration.ofDays(1)))
        val noPart = confirmed(requesterId = 1, receiverId = 4, startAt = NOW.plus(Duration.ofDays(2)))

        val response = upcomingAppointments()

        assertThat(response.appointments.map { it.requestId }).containsExactly(withdrawn.idValue(), noPart.idValue())
        assertThat(response.appointments[0].counterpart.name).isEqualTo("디퍼5")
        assertThat(response.appointments[0].counterpart.part).isEqualTo(MemberPart.IOS)
        assertThat(response.appointments[1].counterpart.part).isNull()
    }

    @Test
    fun `예정된 약속은 시작 시각이 이른 순이고 같은 시각이면 신청 ID 가 작은 순으로 한 건씩 끝까지 이어 읽는다`() {
        val sameTime = NOW.plus(Duration.ofDays(2))
        val past = confirmed(requesterId = 1, receiverId = 2, startAt = NOW)
        val latest = confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofDays(9)))
        val tieLow = confirmed(requesterId = 1, receiverId = 3, startAt = sameTime)
        val tieMiddle = confirmed(requesterId = 4, receiverId = 1, startAt = sameTime)
        val tieHigh = confirmed(requesterId = 2, receiverId = 1, startAt = sameTime)
        val soonest = confirmed(requesterId = 3, receiverId = 1, startAt = NOW.plusNanos(1_000))
        val justAfterTie = confirmed(requesterId = 1, receiverId = 4, startAt = sameTime.plusNanos(1_000))
        val expected = listOf(soonest, tieLow, tieMiddle, tieHigh, justAfterTie, latest).map { it.idValue() }

        val pages =
            generateSequence(upcomingAppointments(size = 1)) { page ->
                page.nextCursor?.let { upcomingAppointments(cursor = it, size = 1) }
            }.take(maxPages).toList()

        assertThat(pages.flatMap { page -> page.appointments.map { it.requestId } }).containsExactlyElementsOf(expected)
        assertThat(pages.flatMap { page -> page.appointments.map { it.requestId } }).doesNotContain(past.idValue())
        assertThat(pages).allSatisfy { assertThat(it.appointments).hasSize(1) }
        assertThat(pages.map { it.hasNext }).containsExactly(true, true, true, true, true, false)
        // 건수는 페이지와 무관하게 예정된 약속 전체의 수다.
        assertThat(pages.map { it.totalCount }).containsOnly(6L)
        assertThat(pages[1].nextCursor)
            .isEqualTo(CoffeeChatMyRequestCursorCodec.encode(CoffeeChatMyRequestKey(sameTime, tieLow.requireId())))
        assertThat(pages.last().nextCursor).isNull()
    }

    @Test
    fun `예정된 약속은 페이지 크기를 바꿔도 같은 순서로 빠짐없이 한 번씩만 나온다`() {
        val sameTime = NOW.plus(Duration.ofDays(1))
        val appointments =
            (0 until 7).map { index ->
                // 앞의 넷은 같은 시각, 뒤의 셋은 1 마이크로초씩 늦다.
                val startAt = if (index < 4) sameTime else sameTime.plusNanos(1_000L * (index - 3))
                confirmed(requesterId = 1, receiverId = 2L + index % 3, startAt = startAt).idValue()
            }

        (1..8).forEach { size ->
            val pages =
                generateSequence(upcomingAppointments(size = size)) { page ->
                    page.nextCursor?.let { upcomingAppointments(cursor = it, size = size) }
                }.take(maxPages).toList()

            assertThat(pages.flatMap { page -> page.appointments.map { it.requestId } })
                .describedAs("size=$size")
                .containsExactlyElementsOf(appointments)
            assertThat(pages.dropLast(1)).allSatisfy { assertThat(it.appointments).hasSize(size) }
            assertThat(pages.last().hasNext).isFalse()
        }
    }

    @Test
    fun `예정된 약속의 건수와 목록은 같은 판정 시각으로 읽고 한 건 더 읽어 다음 페이지를 판단한다`() {
        repeat(3) { confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofDays(1L + it))) }
        fixture.lists.calls.clear()
        fixture.requests.requests.bulkQueries.clear()

        val exact = upcomingAppointments(size = 3)

        assertThat(exact.appointments).hasSize(3)
        assertThat(exact.hasNext).isFalse()
        assertThat(exact.nextCursor).isNull()
        assertThat(fixture.lists.calls.map { it.query }).containsExactly("upcomingCount", "upcoming")
        assertThat(fixture.lists.calls.map { it.at }.distinct()).containsExactly(NOW)
        assertThat(fixture.lists.calls.last().limit).isEqualTo(4)
        assertThat(fixture.requests.requests.bulkQueries).hasSize(1)
        assertThat(fixture.lists.counterpartQueries).containsExactly(setOf(2L))
    }

    @Test
    fun `다른 목록에서 받은 커서를 보내도 예정된 약속의 조건 안에서 그 위치 뒤만 읽는다`() {
        val past = confirmed(requesterId = 1, receiverId = 2, startAt = NOW.minus(Duration.ofDays(3)))
        val soon = confirmed(requesterId = 1, receiverId = 3, startAt = NOW.plus(Duration.ofDays(1)))
        val later = confirmed(requesterId = 4, receiverId = 1, startAt = NOW.plus(Duration.ofDays(5)))
        val pastCursor =
            pastAppointments(size = 1).appointments.single().let { item ->
                CoffeeChatMyRequestCursorCodec.encode(CoffeeChatMyRequestKey(item.confirmedStartAt, past.requireId()))
            }
        val middle = CoffeeChatMyRequestCursorCodec.encode(CoffeeChatMyRequestKey(NOW.plus(Duration.ofDays(2)), past.requireId()))

        // 지난 약속의 위치를 보내도 지난 약속이 예정 목록에 딸려 나오지 않는다.
        assertThat(upcomingAppointments(cursor = pastCursor).appointments.map { it.requestId })
            .containsExactly(soon.idValue(), later.idValue())
        assertThat(upcomingAppointments(cursor = middle).appointments.map { it.requestId }).containsExactly(later.idValue())
        assertThat(upcomingAppointments(cursor = middle).totalCount).isEqualTo(2)
    }

    // ── 신청함 ────────────────────────────────────────────────────────────────

    @Test
    fun `신청함은 보낸 신청과 받은 신청을 방향과 지금 응답자와 가능한 행동으로 구분해 준다`() {
        val sent = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(120))
        val received = pending(requesterId = 3, receiverId = 1, requestedAt = NOW.minusSeconds(60))

        val response = pendingRequests()

        assertThat(response.requests.map { it.requestId }).containsExactly(received.idValue(), sent.idValue())
        val receivedItem = response.requests[0]
        assertThat(receivedItem.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(receivedItem.currentResponder).isTrue()
        assertThat(receivedItem.availableActions).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(receivedItem.counterpart.memberId).isEqualTo(3L)
        assertThat(receivedItem.counterpart.name).isEqualTo("디퍼3")
        assertThat(receivedItem.counterpart.part).isEqualTo(MemberPart.WEB)
        assertThat(receivedItem.requestedAt).isEqualTo(NOW.minusSeconds(60))
        assertThat(receivedItem.currentRound.roundNo).isEqualTo(1)
        assertThat(receivedItem.currentRound.firstProposedAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(receivedItem.currentRound.secondProposedAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(receivedItem.currentRound.responseDueAt).isEqualTo(received.responseDueAt)
        assertThat(receivedItem.viewedByReceiver).isFalse()
        val sentItem = response.requests[1]
        assertThat(sentItem.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(sentItem.currentResponder).isFalse()
        assertThat(sentItem.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(sentItem.counterpart.memberId).isEqualTo(2L)
        assertThat(response.hasNext).isFalse()
        assertThat(response.nextCursor).isNull()
    }

    @Test
    fun `신청함의 건수는 고른 방향과 무관하게 전체와 받음과 보냄을 모두 준다`() {
        pending(requesterId = 1, receiverId = 2)
        pending(requesterId = 1, receiverId = 3)
        val received = pending(requesterId = 4, receiverId = 1)
        pending(requesterId = 2, receiverId = 3)

        CoffeeChatMyRequestDirectionFilter.entries.forEach { filter ->
            val counts = pendingRequests(filter).counts

            assertThat(counts.all).describedAs(filter.name).isEqualTo(3)
            assertThat(counts.received).describedAs(filter.name).isEqualTo(1)
            assertThat(counts.sent).describedAs(filter.name).isEqualTo(2)
        }
        assertThat(pendingRequests(CoffeeChatMyRequestDirectionFilter.ALL).requests).hasSize(3)
        assertThat(pendingRequests(CoffeeChatMyRequestDirectionFilter.RECEIVED).requests.map { it.requestId })
            .containsExactly(received.idValue())
        assertThat(pendingRequests(CoffeeChatMyRequestDirectionFilter.SENT).requests.map { it.direction })
            .containsExactly(CoffeeChatRequestDirection.SENT, CoffeeChatRequestDirection.SENT)
    }

    @Test
    fun `응답 기한이 된 순간 신청함에서 빠지고 성사되지 않은 신청에 만료로 들어간다`() {
        val dueAt = NOW.plus(Duration.ofHours(1))
        val request = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(600), responseDueAt = dueAt)

        fixture.clock.now = dueAt.minusNanos(1_000)
        assertThat(pendingRequests().requests.map { it.requestId }).containsExactly(request.idValue())
        assertThat(pendingRequests().counts.all).isEqualTo(1)
        assertThat(unmatchedRequests().totalCount).isZero()
        assertThat(unmatchedRequests().requests).isEmpty()

        fixture.clock.now = dueAt
        assertThat(pendingRequests().requests).isEmpty()
        assertThat(pendingRequests().counts.all).isZero()
        assertThat(pendingRequests().counts.sent).isZero()
        val unmatched = unmatchedRequests()
        assertThat(unmatched.totalCount).isEqualTo(1)
        assertThat(unmatched.requests.single().requestId).isEqualTo(request.idValue())
        assertThat(unmatched.requests.single().status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(unmatched.requests.single().closedAt).isEqualTo(dueAt)
    }

    @Test
    fun `두 후보 일시가 모두 지난 받은 신청은 신청함에 남되 수락은 할 수 없다`() {
        pending(
            requesterId = 2,
            receiverId = 1,
            firstProposedAt = NOW.minusSeconds(7_200),
            secondProposedAt = NOW.minusSeconds(3_600),
        )

        val item = pendingRequests().requests.single()

        assertThat(item.currentResponder).isTrue()
        assertThat(item.availableActions).containsExactly(CoffeeChatRequestAction.REJECT)
    }

    // ── 신청함의 콕 찌르기: 신청 상세·알림함과 같은 판정 ─────────────────────────────────────

    @Test
    fun `신청함의 콕 찌르기는 신청 후 정확히 48시간이 된 순간부터 생기고 그 직전에는 없으며 신청 상세와 같다`() {
        val request = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)

        fixture.clock.now = hours(48).minus(1, ChronoUnit.MICROS)
        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertSameAsDetailAndInbox(me, request)

        fixture.clock.now = hours(48)
        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertSameAsDetailAndInbox(me, request)

        fixture.clock.now = hours(48).plus(1, ChronoUnit.MICROS)
        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertSameAsDetailAndInbox(me, request)

        // 응답 기한 직전까지 남아 있다. 기한이 되면 신청함에서 빠지고 상세의 행동도 없다.
        fixture.clock.now = request.responseDueAt.minus(1, ChronoUnit.MICROS)
        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertSameAsDetailAndInbox(me, request)
    }

    @Test
    fun `받은 회원의 신청함에는 48시간이 지나도 콕 찌르기가 없고 신청 상세와 같다`() {
        val request = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)
        fixture.clock.now = hours(48)

        assertThat(listedActions(other, request)).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertSameAsDetailAndInbox(other, request)
        // 같은 순간 신청한 회원의 신청함에는 있다.
        assertThat(listedActions(me, request)).contains(CoffeeChatRequestAction.NUDGE)
    }

    @Test
    fun `이미 찌른 신청은 신청함에서 콕 찌르기가 빠지고 신청 상세와 같다`() {
        val request = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)
        fixture.clock.now = hours(48)
        assertThat(listedActions(me, request)).contains(CoffeeChatRequestAction.NUDGE)

        fixture.requests.nudgeService.nudge(me, request.requireId())

        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertSameAsDetailAndInbox(me, request)
        fixture.clock.now = hours(60)
        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertSameAsDetailAndInbox(me, request)
    }

    @Test
    fun `다른 회차에서 찌른 기록과 다른 종류의 처리 기록은 신청함의 콕 찌르기를 막지 않는다`() {
        val request = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)
        fixture.requests.reminders.put(request.requireId(), CoffeeChatReminderKind.NUDGE, hours(10), roundNo = 2)
        fixture.requests.reminders.put(request.requireId(), CoffeeChatReminderKind.NO_RESPONSE_NOTICE, hours(24))
        fixture.clock.now = hours(48)

        assertThat(listedActions(me, request)).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertSameAsDetailAndInbox(me, request)
    }

    @Test
    fun `수락과 거절과 철회와 만료 뒤에는 신청함에 없고 신청 상세에도 콕 찌르기가 없다`() {
        fixture.requests.deeper(5)
        val accepted = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)
        val rejected = pending(requesterId = 1, receiverId = 3, requestedAt = NOW)
        val withdrawn = pending(requesterId = 1, receiverId = 4, requestedAt = NOW)
        val expired = pending(requesterId = 1, receiverId = 5, requestedAt = NOW, responseDueAt = hours(49))
        fixture.clock.now = hours(48)
        // 끝나기 전에는 네 건 모두 찌를 수 있다.
        assertThat(pendingRequests().requests.map { CoffeeChatRequestAction.NUDGE in it.availableActions })
            .containsExactly(true, true, true, true)

        fixture.requests.responseService.accept(other, accepted.requireId(), CoffeeChatRequestAcceptRequest(MONDAY_19))
        fixture.requests.responseService.reject(
            third,
            rejected.requireId(),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.SCHEDULE_MISMATCH, detail = null),
        )
        fixture.requests.responseService.withdraw(me, withdrawn.requireId())
        fixture.clock.now = hours(49)

        assertThat(pendingRequests().requests).isEmpty()
        listOf(accepted, rejected, withdrawn, expired).forEach { request ->
            assertThat(fixture.requests.queryService.getDetail(me, request.requireId()).availableActions)
                .describedAs("request ${request.idValue()}")
                .isEmpty()
            assertThat(inboxActions(me, request)).describedAs("request ${request.idValue()}").isEmpty()
        }
    }

    @Test
    fun `한 페이지에 찌를 수 있는 신청과 없는 신청이 섞여 있어도 건마다 신청 상세와 같고 찌른 기록은 한 번에 읽는다`() {
        val nudged = pending(requesterId = 1, receiverId = 2, requestedAt = NOW)
        val nudgeable = pending(requesterId = 1, receiverId = 3, requestedAt = NOW.plusSeconds(1))
        val young = pending(requesterId = 1, receiverId = 4, requestedAt = hours(1))
        val received = pending(requesterId = 2, receiverId = 1, requestedAt = NOW.plusSeconds(2))
        fixture.clock.now = hours(48).plusSeconds(10)
        fixture.requests.nudgeService.nudge(me, nudged.requireId())
        fixture.requests.reminders.recordQueries.clear()

        val listed = pendingRequests().requests.associate { it.requestId to it.availableActions }

        assertThat(fixture.requests.reminders.recordQueries).hasSize(1)
        // 48시간이 안 된 신청과 받은 신청은 기록 조회 대상에서도 빠진다.
        assertThat(fixture.requests.reminders.recordQueries.single())
            .containsExactlyInAnyOrder(nudged.idValue(), nudgeable.idValue())
        assertThat(listed[nudged.idValue()]).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(listed[nudgeable.idValue()]).containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertThat(listed[young.idValue()]).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(listed[received.idValue()]).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        listOf(nudged, nudgeable, young, received).forEach { assertSameAsDetailAndInbox(me, it) }
    }

    @Test
    fun `신청함을 페이지로 나눠 읽어도 페이지마다 찌른 기록을 한 번씩만 읽고 행동은 한 번에 읽은 것과 같다`() {
        val requests = (0L until 5L).map { pending(requesterId = 1, receiverId = 2, requestedAt = NOW.plusSeconds(it)) }
        fixture.clock.now = hours(48).plusSeconds(10)
        fixture.requests.nudgeService.nudge(me, requests[1].requireId())
        fixture.requests.nudgeService.nudge(me, requests[3].requireId())
        val whole = pendingRequests().requests.associate { it.requestId to it.availableActions }
        fixture.requests.reminders.recordQueries.clear()

        val first = pendingRequests(size = 2)
        val second = pendingRequests(cursor = first.nextCursor, size = 2)
        val last = pendingRequests(cursor = second.nextCursor, size = 2)

        assertThat(fixture.requests.reminders.recordQueries.map { it.size }).containsExactly(2, 2, 1)
        val paged = listOf(first, second, last).flatMap { it.requests }.associate { it.requestId to it.availableActions }
        assertThat(paged).isEqualTo(whole)
        assertThat(paged.filterValues { CoffeeChatRequestAction.NUDGE in it }.keys)
            .containsExactlyInAnyOrder(requests[0].idValue(), requests[2].idValue(), requests[4].idValue())
    }

    @Test
    fun `받은 회원이 열어 본 신청은 양쪽 신청함에 열람한 것으로 나오고 목록 조회는 열람을 기록하지 않는다`() {
        val unseen = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(120))
        val seen = pending(requesterId = 1, receiverId = 3, requestedAt = NOW.minusSeconds(60))
        fixture.requests.responseService.recordFirstView(third, seen.requireId())

        assertThat(pendingRequests().requests.map { it.requestId to it.viewedByReceiver })
            .containsExactly(seen.idValue() to true, unseen.idValue() to false)
        assertThat(service.getPendingRequests(third, CoffeeChatMyRequestDirectionFilter.ALL, null, 20).requests.single().viewedByReceiver)
            .isTrue()
        // 받은 회원이 신청함을 여러 번 읽어도 열람은 기록되지 않는다.
        repeat(2) { service.getPendingRequests(other, CoffeeChatMyRequestDirectionFilter.RECEIVED, null, 20) }
        assertThat(fixture.requests.requests.get(unseen.requireId()).firstViewedAt).isNull()
    }

    @Test
    fun `신청함은 신청 시각이 늦은 순이고 같은 시각이면 신청 ID 가 큰 순으로 페이지를 이어 간다`() {
        val sameTime = NOW.minusSeconds(300)
        val oldest = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(900))
        val tieLow = pending(requesterId = 1, receiverId = 3, requestedAt = sameTime)
        val tieHigh = pending(requesterId = 4, receiverId = 1, requestedAt = sameTime)
        val newest = pending(requesterId = 2, receiverId = 1, requestedAt = NOW.minusSeconds(10))

        val first = pendingRequests(size = 2)
        val second = pendingRequests(cursor = first.nextCursor, size = 2)

        assertThat(first.requests.map { it.requestId }).containsExactly(newest.idValue(), tieHigh.idValue())
        assertThat(first.hasNext).isTrue()
        assertThat(first.nextCursor)
            .isEqualTo(CoffeeChatMyRequestCursorCodec.encode(CoffeeChatMyRequestKey(sameTime, tieHigh.requireId())))
        assertThat(second.requests.map { it.requestId }).containsExactly(tieLow.idValue(), oldest.idValue())
        assertThat(second.hasNext).isFalse()
        assertThat(second.nextCursor).isNull()
        // 건수는 페이지와 무관하다.
        assertThat(first.counts.all).isEqualTo(4)
        assertThat(second.counts.all).isEqualTo(4)
    }

    @Test
    fun `페이지 크기만큼만 남았으면 다음 페이지가 없다고 답한다`() {
        repeat(3) { pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(100L + it)) }

        val exact = pendingRequests(size = 3)

        assertThat(exact.requests).hasSize(3)
        assertThat(exact.hasNext).isFalse()
        assertThat(exact.nextCursor).isNull()
        assertThat(fixture.lists.calls.last { it.query == "pending" }.limit).isEqualTo(4)
    }

    @Test
    fun `한 요청의 건수와 목록은 같은 판정 시각으로 읽고 신청과 상대는 페이지마다 한 번씩만 읽는다`() {
        pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(30))
        pending(requesterId = 1, receiverId = 3, requestedAt = NOW.minusSeconds(20))
        pending(requesterId = 2, receiverId = 1, requestedAt = NOW.minusSeconds(10))
        fixture.lists.calls.clear()
        fixture.requests.requests.bulkQueries.clear()

        pendingRequests()

        assertThat(fixture.lists.calls.map { it.query }).containsExactly("pendingCount", "pending")
        assertThat(fixture.lists.calls.map { it.at }.distinct()).containsExactly(NOW)
        assertThat(fixture.lists.calls.map { it.memberId }.distinct()).containsExactly(me)
        assertThat(fixture.requests.requests.bulkQueries).hasSize(1)
        assertThat(fixture.lists.counterpartQueries).containsExactly(setOf(2L, 3L))
        // 찌른 기록도 페이지마다 한 번만 읽는다. 찌를 조건이 되는 신청이 없으면 읽을 신청도 없다.
        assertThat(fixture.requests.reminders.recordQueries).hasSize(1)
        assertThat(fixture.requests.reminders.recordQueries.single()).isEmpty()
    }

    @Test
    fun `대상이 없으면 건수는 0 이고 목록은 비어 있으며 신청과 상대를 읽지 않는다`() {
        val pending = pendingRequests()
        val past = pastAppointments()
        val unmatched = unmatchedRequests()
        val upcoming = upcomingAppointments()

        assertThat(upcoming.totalCount).isZero()
        assertThat(upcoming.appointments).isEmpty()
        assertThat(upcoming.hasNext).isFalse()
        assertThat(upcoming.nextCursor).isNull()
        assertThat(listOf(pending.counts.all, pending.counts.received, pending.counts.sent)).containsOnly(0L)
        assertThat(pending.requests).isEmpty()
        assertThat(pending.hasNext).isFalse()
        assertThat(pending.nextCursor).isNull()
        assertThat(past.metCount).isZero()
        assertThat(past.totalCount).isZero()
        assertThat(past.appointments).isEmpty()
        assertThat(past.nextCursor).isNull()
        assertThat(unmatched.totalCount).isZero()
        assertThat(unmatched.requests).isEmpty()
        assertThat(unmatched.nextCursor).isNull()
        assertThat(fixture.requests.requests.bulkQueries).isEmpty()
        assertThat(fixture.lists.counterpartQueries).isEmpty()
        assertThat(fixture.requests.reminders.recordQueries.flatten()).isEmpty()
    }

    @Test
    fun `페이지 크기가 1 에서 50 밖이거나 커서를 해석할 수 없으면 조회하지 않고 GLOBAL-400-01 이다`() {
        pending(requesterId = 1, receiverId = 2)
        fixture.lists.calls.clear()

        listOf(0, -1, 51, Int.MAX_VALUE).forEach { size ->
            assertInvalidInput { upcomingAppointments(size = size) }
            assertInvalidInput { pendingRequests(size = size) }
            assertInvalidInput { pastAppointments(size = size) }
            assertInvalidInput { unmatchedRequests(size = size) }
        }
        assertInvalidInput { upcomingAppointments(cursor = "!!!") }
        assertInvalidInput { upcomingAppointments(cursor = "") }
        assertInvalidInput { pendingRequests(cursor = "!!!") }
        assertInvalidInput { pastAppointments(cursor = "") }
        assertInvalidInput { unmatchedRequests(cursor = "abc") }
        assertThat(fixture.lists.calls).isEmpty()

        assertThat(pendingRequests(size = 1).requests).hasSize(1)
        assertThat(pendingRequests(size = 50).requests).hasSize(1)
    }

    // ── 히스토리: 만남 기록 ───────────────────────────────────────────────────────

    @Test
    fun `만남 기록은 시작 시각이 지난 확정 약속을 늦은 순으로 주고 오픈채팅 링크 없이 방향과 상대와 장소를 담는다`() {
        val older = confirmed(requesterId = 1, receiverId = 2, startAt = NOW.minus(Duration.ofDays(10)))
        val recent = confirmed(requesterId = 3, receiverId = 1, startAt = NOW.minus(Duration.ofDays(2)))
        confirmed(requesterId = 1, receiverId = 4, startAt = NOW.plus(Duration.ofDays(2)))

        val response = pastAppointments()

        assertThat(response.metCount).isEqualTo(2)
        assertThat(response.totalCount).isEqualTo(2)
        assertThat(response.appointments.map { it.requestId }).containsExactly(recent.idValue(), older.idValue())
        val item = response.appointments[0]
        assertThat(item.confirmedStartAt).isEqualTo(NOW.minus(Duration.ofDays(2)))
        assertThat(item.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(item.counterpart.memberId).isEqualTo(3L)
        assertThat(item.place.name).isEqualTo(PLACE_NAME)
        assertThat(response.appointments[1].direction).isEqualTo(CoffeeChatRequestDirection.SENT)
    }

    @Test
    fun `거절과 만료와 철회와 대기 신청은 만난 횟수에 들어가지 않는다`() {
        confirmed(requesterId = 1, receiverId = 2, startAt = NOW.minus(Duration.ofDays(1)))
        closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 3)
        closed(CoffeeChatRequestStatus.EXPIRED, requesterId = 1, receiverId = 4)
        closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 3, receiverId = 1)
        pending(requesterId = 4, receiverId = 1)
        confirmed(requesterId = 2, receiverId = 3, startAt = NOW.minus(Duration.ofDays(1)))

        val response = pastAppointments()

        assertThat(response.metCount).isEqualTo(1)
        assertThat(response.totalCount).isEqualTo(1)
        assertThat(response.appointments).hasSize(1)
        assertThat(unmatchedRequests().totalCount).isEqualTo(3)
    }

    @Test
    fun `달을 주면 한국 시간으로 그 달에 시작한 약속만 주고 만난 횟수는 전체를 유지한다`() {
        fixture.clock.now = Instant.parse("2027-03-01T00:00:00Z")
        val novemberLast = confirmed(requesterId = 1, receiverId = 2, startAt = Instant.parse("2026-11-30T14:59:59.999999Z"))
        val decemberFirst = confirmed(requesterId = 1, receiverId = 3, startAt = Instant.parse("2026-11-30T15:00:00Z"))
        val decemberLast = confirmed(requesterId = 4, receiverId = 1, startAt = Instant.parse("2026-12-31T14:59:59.999999Z"))
        val januaryFirst = confirmed(requesterId = 2, receiverId = 1, startAt = Instant.parse("2026-12-31T15:00:00Z"))

        val december = pastAppointments(month = "2026-12")
        val november = pastAppointments(month = "2026-11")
        val january = pastAppointments(month = "2027-01")
        val february = pastAppointments(month = "2027-02")

        assertThat(december.metCount).isEqualTo(4)
        assertThat(december.totalCount).isEqualTo(2)
        assertThat(december.appointments.map { it.requestId }).containsExactly(decemberLast.idValue(), decemberFirst.idValue())
        assertThat(november.appointments.map { it.requestId }).containsExactly(novemberLast.idValue())
        assertThat(january.appointments.map { it.requestId }).containsExactly(januaryFirst.idValue())
        assertThat(february.metCount).isEqualTo(4)
        assertThat(february.totalCount).isZero()
        assertThat(february.appointments).isEmpty()
        assertThat(pastAppointments(month = null).totalCount).isEqualTo(4)
        assertThat(pastAppointments(month = "").totalCount).isEqualTo(4)
    }

    @Test
    fun `달 안에서도 아직 시작하지 않은 약속은 만남 기록에 넣지 않는다`() {
        fixture.clock.now = Instant.parse("2026-12-15T00:00:00Z")
        val past = confirmed(requesterId = 1, receiverId = 2, startAt = Instant.parse("2026-12-10T10:00:00Z"))
        confirmed(requesterId = 1, receiverId = 3, startAt = Instant.parse("2026-12-20T10:00:00Z"))

        val december = pastAppointments(month = "2026-12")

        assertThat(december.metCount).isEqualTo(1)
        assertThat(december.totalCount).isEqualTo(1)
        assertThat(december.appointments.map { it.requestId }).containsExactly(past.idValue())
    }

    @Test
    fun `달의 형식이 틀리면 조회하지 않고 GLOBAL-400-01 이다`() {
        fixture.lists.calls.clear()

        listOf("2026-13", "2026-1", "202612", "2026-12-01", "last", " ", "9999-01", "1969-12").forEach { month ->
            assertInvalidInput { pastAppointments(month = month) }
        }
        assertThat(fixture.lists.calls).isEmpty()
    }

    @Test
    fun `만남 기록은 달 조건을 유지한 채 커서로 이어 읽는다`() {
        fixture.clock.now = Instant.parse("2027-03-01T00:00:00Z")
        val ids =
            (1..5).map { day ->
                confirmed(requesterId = 1, receiverId = 2, startAt = Instant.parse("2026-12-0${day}T10:00:00Z")).idValue()
            }
        confirmed(requesterId = 1, receiverId = 3, startAt = Instant.parse("2026-11-10T10:00:00Z"))

        val first = pastAppointments(month = "2026-12", size = 2)
        val second = pastAppointments(month = "2026-12", cursor = first.nextCursor, size = 2)
        val third = pastAppointments(month = "2026-12", cursor = second.nextCursor, size = 2)

        assertThat(first.appointments.map { it.requestId }).containsExactly(ids[4], ids[3])
        assertThat(second.appointments.map { it.requestId }).containsExactly(ids[2], ids[1])
        assertThat(third.appointments.map { it.requestId }).containsExactly(ids[0])
        assertThat(listOf(first.hasNext, second.hasNext, third.hasNext)).containsExactly(true, true, false)
        assertThat(listOf(first, second, third).map { it.totalCount }).containsOnly(5L)
        assertThat(listOf(first, second, third).map { it.metCount }).containsOnly(6L)
    }

    // ── 히스토리: 성사되지 않은 신청 ──────────────────────────────────────────────────

    @Test
    fun `성사되지 않은 신청은 끝난 시각이 늦은 순이고 누가 끝냈는지 상태와 방향과 응답자로 구분된다`() {
        val rejectedByOther =
            closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 2, changedAt = NOW.minusSeconds(100))
        val rejectedByMe =
            closed(CoffeeChatRequestStatus.REJECTED, requesterId = 3, receiverId = 1, changedAt = NOW.minusSeconds(200))
        val withdrawnByMe =
            closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 1, receiverId = 4, changedAt = NOW.minusSeconds(300))
        val withdrawnByOther =
            closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 2, receiverId = 1, changedAt = NOW.minusSeconds(400))

        val response = unmatchedRequests()

        assertThat(response.totalCount).isEqualTo(4)
        assertThat(response.requests.map { it.requestId })
            .containsExactly(rejectedByOther.idValue(), rejectedByMe.idValue(), withdrawnByMe.idValue(), withdrawnByOther.idValue())
        assertThat(response.requests.map { Triple(it.status, it.direction, it.currentResponder) })
            .containsExactly(
                Triple(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestDirection.SENT, false),
                Triple(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestDirection.RECEIVED, true),
                Triple(CoffeeChatRequestStatus.WITHDRAWN, CoffeeChatRequestDirection.SENT, false),
                Triple(CoffeeChatRequestStatus.WITHDRAWN, CoffeeChatRequestDirection.RECEIVED, true),
            )
        assertThat(response.requests.map { it.closedAt })
            .containsExactly(NOW.minusSeconds(100), NOW.minusSeconds(200), NOW.minusSeconds(300), NOW.minusSeconds(400))
        assertThat(response.requests[0].counterpart.memberId).isEqualTo(2L)
        assertThat(response.requests[0].requestedAt).isEqualTo(rejectedByOther.requestedAt)
    }

    @Test
    fun `만료는 배치가 상태를 바꿨든 아니든 응답 기한을 끝난 시각으로 삼아 같은 자리에 놓인다`() {
        val storedDue = NOW.minusSeconds(500)
        val stored =
            fixture.requests.existingRequest(
                requesterId = 1,
                receiverId = 2,
                status = CoffeeChatRequestStatus.EXPIRED,
                requestedAt = NOW.minus(Duration.ofDays(8)),
                statusChangedAt = NOW.minusSeconds(5),
                responseDueAt = storedDue,
            )
        val overdueDue = NOW.minusSeconds(50)
        val overdue =
            pending(requesterId = 3, receiverId = 1, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = overdueDue)
        val before = unmatchedRequests()

        // 만료 배치가 기한이 지난 대기 신청의 상태를 바꾼다.
        fixture.requests.requests.changeStatus(overdue.requireId(), CoffeeChatRequestStatus.EXPIRED, NOW)
        val after = unmatchedRequests()

        assertThat(before.requests.map { it.requestId }).containsExactly(overdue.idValue(), stored.idValue())
        assertThat(before.requests.map { it.status }).containsOnly(CoffeeChatRequestStatus.EXPIRED)
        assertThat(before.requests.map { it.closedAt }).containsExactly(overdueDue, storedDue)
        assertThat(before.requests.map { it.currentResponder }).containsExactly(true, false)
        assertThat(after).isEqualTo(before)
    }

    @Test
    fun `재신청 가능 시각은 내가 보낸 신청이 거절되거나 만료됐을 때만 준다`() {
        val rejectedAt = NOW.minusSeconds(3_600)
        val expiredDue = NOW.minus(Duration.ofDays(10))
        val sentRejected = closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 2, changedAt = rejectedAt)
        val sentExpired =
            fixture.requests.existingRequest(
                requesterId = 1,
                receiverId = 3,
                status = CoffeeChatRequestStatus.EXPIRED,
                requestedAt = NOW.minus(Duration.ofDays(17)),
                statusChangedAt = NOW.minus(Duration.ofDays(9)),
                responseDueAt = expiredDue,
            )
        val sentOverdueDue = NOW.minusSeconds(10)
        val sentOverdue =
            pending(requesterId = 1, receiverId = 4, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = sentOverdueDue)
        val sentWithdrawn = closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 1, receiverId = 2, changedAt = NOW.minusSeconds(7_200))
        val receivedRejected = closed(CoffeeChatRequestStatus.REJECTED, requesterId = 3, receiverId = 1, changedAt = NOW.minusSeconds(9_000))
        val receivedExpired =
            pending(requesterId = 4, receiverId = 1, requestedAt = NOW.minus(Duration.ofDays(8)), responseDueAt = NOW.minus(Duration.ofDays(1)))

        val reapply = unmatchedRequests().requests.associate { it.requestId to it.reapplyAvailableAt }

        assertThat(reapply[sentRejected.idValue()]).isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        // 이미 지난 시각도 그대로 준다.
        assertThat(reapply[sentExpired.idValue()]).isEqualTo(expiredDue.plus(Duration.ofDays(7)))
        assertThat(reapply[sentOverdue.idValue()]).isEqualTo(sentOverdueDue.plus(Duration.ofDays(7)))
        assertThat(reapply[sentWithdrawn.idValue()]).isNull()
        assertThat(reapply[receivedRejected.idValue()]).isNull()
        assertThat(reapply[receivedExpired.idValue()]).isNull()
        assertThat(reapply).hasSize(6)
    }

    @Test
    fun `성사되지 않은 신청의 재신청 가능 시각은 신청 상세와 같다`() {
        val rejected = closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 2, changedAt = NOW.minusSeconds(60))
        val overdue =
            pending(requesterId = 1, receiverId = 3, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = NOW.minusSeconds(1))

        val listed = unmatchedRequests().requests.associate { it.requestId to it.reapplyAvailableAt }

        listOf(rejected, overdue).forEach { request ->
            val detail = fixture.requests.queryService.getDetail(me, request.requireId())
            assertThat(listed[request.idValue()]).isNotNull().isEqualTo(detail.reapplyAvailableAt)
        }
    }

    @Test
    fun `성사되지 않은 신청은 끝난 시각이 같으면 신청 ID 가 큰 순으로 페이지를 이어 간다`() {
        val sameTime = NOW.minusSeconds(100)
        val low = closed(CoffeeChatRequestStatus.REJECTED, requesterId = 1, receiverId = 2, changedAt = sameTime)
        val middle = closed(CoffeeChatRequestStatus.WITHDRAWN, requesterId = 3, receiverId = 1, changedAt = sameTime)
        val high =
            pending(requesterId = 1, receiverId = 4, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = sameTime)

        val first = unmatchedRequests(size = 1)
        val second = unmatchedRequests(cursor = first.nextCursor, size = 1)
        val third = unmatchedRequests(cursor = second.nextCursor, size = 1)

        assertThat(listOf(first, second, third).flatMap { page -> page.requests.map { it.requestId } })
            .containsExactly(high.idValue(), middle.idValue(), low.idValue())
        assertThat(listOf(first.hasNext, second.hasNext, third.hasNext)).containsExactly(true, true, false)
        assertThat(listOf(first, second, third).map { it.totalCount }).containsOnly(3L)
    }

    // ── 목록 사이의 이동과 당사자 확인 ────────────────────────────────────────────────

    @Test
    fun `수락하면 신청함에서 예정된 약속으로 옮겨 가고 두 당사자 모두에게 링크가 나온다`() {
        val created = fixture.requests.commandService.create(me, body()).response
        val requestId = CoffeeChatRequestId(created.requestId)
        assertThat(pendingRequests().requests.map { it.requestId }).containsExactly(created.requestId)
        assertThat(upcomingAppointments().appointments).isEmpty()

        fixture.requests.responseService.accept(other, requestId, CoffeeChatRequestAcceptRequest(MONDAY_19))

        assertThat(pendingRequests().requests).isEmpty()
        assertThat(pendingRequests().counts.all).isZero()
        val mine = upcomingAppointments().appointments.single()
        val theirs = upcomingAppointments(other).appointments.single()
        assertThat(mine.requestId).isEqualTo(created.requestId)
        assertThat(mine.confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(mine.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(mine.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        assertThat(theirs.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(theirs.counterpart.memberId).isEqualTo(1L)
        assertThat(theirs.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        assertThat(unmatchedRequests().requests).isEmpty()
        assertThat(pastAppointments().metCount).isZero()
    }

    @Test
    fun `거절하거나 철회하면 신청함에서 성사되지 않은 신청으로 옮겨 간다`() {
        val toReject = CoffeeChatRequestId(fixture.requests.commandService.create(me, body()).response.requestId)
        val toWithdraw =
            CoffeeChatRequestId(fixture.requests.commandService.create(me, body(receiverMemberId = 3)).response.requestId)
        assertThat(pendingRequests().counts.sent).isEqualTo(2)

        fixture.clock.now = NOW.plusSeconds(60)
        fixture.requests.responseService.reject(
            other,
            toReject,
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.SCHEDULE_MISMATCH, detail = null),
        )
        fixture.clock.now = NOW.plusSeconds(120)
        fixture.requests.responseService.withdraw(me, toWithdraw)

        assertThat(pendingRequests().requests).isEmpty()
        assertThat(pendingRequests().counts.all).isZero()
        val unmatched = unmatchedRequests()
        assertThat(unmatched.totalCount).isEqualTo(2)
        assertThat(unmatched.requests.map { Triple(it.requestId, it.status, it.closedAt) })
            .containsExactly(
                Triple(toWithdraw.value, CoffeeChatRequestStatus.WITHDRAWN, NOW.plusSeconds(120)),
                Triple(toReject.value, CoffeeChatRequestStatus.REJECTED, NOW.plusSeconds(60)),
            )
        assertThat(unmatched.requests[0].reapplyAvailableAt).isNull()
        assertThat(unmatched.requests[1].reapplyAvailableAt).isEqualTo(NOW.plusSeconds(60).plus(Duration.ofDays(7)))
        assertThat(service.getUnmatchedRequests(other, null, 20).requests.single().currentResponder).isTrue()
        assertThat(upcomingAppointments().appointments).isEmpty()
        assertThat(pastAppointments().metCount).isZero()
    }

    @Test
    fun `다른 회원끼리의 신청은 어느 목록과 건수에도 섞이지 않는다`() {
        pending(requesterId = 2, receiverId = 3)
        confirmed(requesterId = 2, receiverId = 3, startAt = NOW.plus(Duration.ofDays(1)))
        confirmed(requesterId = 3, receiverId = 4, startAt = NOW.minus(Duration.ofDays(1)))
        closed(CoffeeChatRequestStatus.REJECTED, requesterId = 2, receiverId = 4)

        assertThat(upcomingAppointments().appointments).isEmpty()
        assertThat(pendingRequests().counts.all).isZero()
        assertThat(pendingRequests().requests).isEmpty()
        assertThat(pastAppointments().metCount).isZero()
        assertThat(pastAppointments().appointments).isEmpty()
        assertThat(unmatchedRequests().totalCount).isZero()
        assertThat(unmatchedRequests().requests).isEmpty()
    }

    @Test
    fun `저장소가 다른 회원끼리의 신청을 돌려줘도 응답에 싣지 않는다`() {
        val mine = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60))
        val theirs = pending(requesterId = 2, receiverId = 3, requestedAt = NOW.minusSeconds(30))
        val theirAppointment = confirmed(requesterId = 3, receiverId = 4, startAt = NOW.plus(Duration.ofDays(1)))
        fixture.lists.injectedKeys =
            listOf(
                CoffeeChatMyRequestKey(theirs.requestedAt, theirs.requireId()),
                CoffeeChatMyRequestKey(NOW.plus(Duration.ofDays(1)), theirAppointment.requireId()),
                CoffeeChatMyRequestKey(NOW, CoffeeChatRequestId(999_999)),
            )

        assertThat(pendingRequests().requests.map { it.requestId }).containsExactly(mine.idValue())
        assertThat(upcomingAppointments().appointments).isEmpty()
        assertThat(pastAppointments().appointments).isEmpty()
        assertThat(unmatchedRequests().requests).isEmpty()
    }

    @Test
    fun `상대 회원 행이 없는 신청은 목록에 싣지 않는다`() {
        val kept = pending(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60))
        pending(requesterId = 1, receiverId = 99, requestedAt = NOW.minusSeconds(30))

        assertThat(pendingRequests().requests.map { it.requestId }).containsExactly(kept.idValue())
    }

    @Test
    fun `이전 기수에 주고받은 신청도 내 목록에 나온다`() {
        val previous =
            fixture.requests.existingRequest(
                requesterId = 1,
                receiverId = 2,
                status = CoffeeChatRequestStatus.CONFIRMED,
                requestedAt = NOW.minus(Duration.ofDays(200)),
                cohortId = PREVIOUS_COHORT,
                confirmedStartAt = NOW.minus(Duration.ofDays(190)),
            )

        assertThat(pastAppointments().appointments.map { it.requestId }).containsExactly(previous.idValue())
    }

    private fun upcomingAppointments(
        memberId: MemberId = me,
        cursor: String? = null,
        size: Int = 20,
    ) = service.getUpcomingAppointments(memberId, cursor, size)

    private fun pendingRequests(
        filter: CoffeeChatMyRequestDirectionFilter = CoffeeChatMyRequestDirectionFilter.ALL,
        cursor: String? = null,
        size: Int = 20,
    ) = service.getPendingRequests(me, filter, cursor, size)

    private fun pastAppointments(
        month: String? = null,
        cursor: String? = null,
        size: Int = 20,
    ) = service.getPastAppointments(me, month, cursor, size)

    private fun unmatchedRequests(
        cursor: String? = null,
        size: Int = 20,
    ) = service.getUnmatchedRequests(me, cursor, size)

    private fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant = NOW.minusSeconds(60),
        responseDueAt: Instant = requestedAt.plus(CoffeeChatRequest.RESPONSE_PERIOD),
        firstProposedAt: Instant = FIRST_PROPOSED_AT,
        secondProposedAt: Instant = SECOND_PROPOSED_AT,
    ): CoffeeChatRequest =
        fixture.requests.existingRequest(
            requesterId = requesterId,
            receiverId = receiverId,
            requestedAt = requestedAt,
            responseDueAt = responseDueAt,
            firstProposedAt = firstProposedAt,
            secondProposedAt = secondProposedAt,
        )

    private fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
    ): CoffeeChatRequest =
        fixture.requests.existingRequest(
            requesterId = requesterId,
            receiverId = receiverId,
            status = CoffeeChatRequestStatus.CONFIRMED,
            requestedAt = startAt.minus(Duration.ofDays(5)),
            statusChangedAt = startAt.minus(Duration.ofDays(4)),
            confirmedStartAt = startAt,
        )

    private fun closed(
        status: CoffeeChatRequestStatus,
        requesterId: Long,
        receiverId: Long,
        changedAt: Instant = NOW.minusSeconds(60),
    ): CoffeeChatRequest =
        fixture.requests.existingRequest(
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = changedAt.minus(Duration.ofDays(1)),
            statusChangedAt = changedAt,
        )

    private fun CoffeeChatRequest.idValue(): Long = requireId().value

    private fun hours(hours: Long): Instant = NOW.plus(Duration.ofHours(hours))

    /** [viewer] 의 신청함에 나온 [request] 의 가능한 행동. 신청함에 없으면 실패한다. */
    private fun listedActions(
        viewer: MemberId,
        request: CoffeeChatRequest,
    ): List<CoffeeChatRequestAction> =
        service
            .getPendingRequests(viewer, CoffeeChatMyRequestDirectionFilter.ALL, null, 50)
            .requests
            .single { it.requestId == request.idValue() }
            .availableActions

    private fun inboxActions(
        viewer: MemberId,
        request: CoffeeChatRequest,
    ): List<String> {
        val target = InboxNotificationTarget("COFFEE_CHAT_REQUEST", request.idValue())
        return fixture.requests.actionResolver.resolve(viewer, setOf(target)).getValue(target).availableActions
    }

    /** 같은 시각에 [viewer] 가 본 신청함·신청 상세·알림함의 가능한 행동이 순서까지 같다. */
    private fun assertSameAsDetailAndInbox(
        viewer: MemberId,
        request: CoffeeChatRequest,
    ) {
        val listed = listedActions(viewer, request)
        assertThat(listed).isEqualTo(fixture.requests.queryService.getDetail(viewer, request.requireId()).availableActions)
        assertThat(listed.map { it.name }).isEqualTo(inboxActions(viewer, request))
    }

    private fun assertInvalidInput(action: () -> Unit) {
        val thrown = catchThrowable { action() }

        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        assertThat((thrown as BusinessException).getCode()).isEqualTo(GlobalExceptionCode.INVALID_INPUT)
    }
}
