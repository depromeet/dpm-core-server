package core.application.coffeeChat.home.application.service

import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerResponse
import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeCounterpartResponse
import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeResponse
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestPlaceResponse
import core.application.support.CoffeeChatHomeTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.COHORT
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.PREVIOUS_COHORT
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.TestInboxNotificationType
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.OPEN_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.REQUEST_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.RESPONSE_NEEDED
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.UPCOMING_APPOINTMENT
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class CoffeeChatHomeQueryServiceTest {
    private val fixture = CoffeeChatHomeTestFixture()
    private val me = fixture.deeper(1)
    private val other = fixture.deeper(2, teamNumber = 3, part = MemberPart.DESIGN)
    private val third = fixture.deeper(3, teamNumber = 7, part = MemberPart.WEB)

    init {
        (4L..9L).forEach { fixture.deeper(it) }
    }

    // ── 카드 유형 ────────────────────────────────────────────────────────────────

    @Test
    fun `아무것도 없고 커피챗을 열어 둔 회원에게는 먼저 신청하기 안내가 나가고 나머지 값은 비어 있다`() {
        val home = home()

        assertThat(home)
            .usingRecursiveComparison()
            .isEqualTo(
                CoffeeChatHomeResponse(
                    cardType = REQUEST_GUIDE,
                    upcomingAppointmentCount = 0,
                    upcomingAppointments = emptyList(),
                    respondableRequestCount = 0,
                    respondableRequestId = null,
                    isOpen = true,
                    hasUnreadNotification = false,
                    banners = emptyList(),
                ),
            )
    }

    @Test
    fun `확정 약속과 응답할 신청과 열어두기의 모든 조합에서 카드 유형이 우선순위대로 나간다`() {
        // (다가오는 확정 약속 있음, 응답할 받은 신청 있음, 열어 둠) → 카드
        val expected =
            mapOf(
                Triple(true, true, true) to UPCOMING_APPOINTMENT,
                Triple(true, true, false) to UPCOMING_APPOINTMENT,
                Triple(true, false, true) to UPCOMING_APPOINTMENT,
                Triple(true, false, false) to UPCOMING_APPOINTMENT,
                Triple(false, true, true) to RESPONSE_NEEDED,
                Triple(false, true, false) to RESPONSE_NEEDED,
                Triple(false, false, false) to OPEN_GUIDE,
                Triple(false, false, true) to REQUEST_GUIDE,
            )

        expected.forEach { (given, card) ->
            val (hasAppointment, hasRespondable, isOpen) = given
            val each = CoffeeChatHomeTestFixture()
            each.deeper(1, open = isOpen)
            each.deeper(2)
            each.deeper(3)
            if (hasAppointment) each.confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofDays(1)))
            if (hasRespondable) each.pending(requesterId = 3, receiverId = 1)

            val home = each.service.getHome(MemberId(1))

            assertThat(home.cardType)
                .describedAs("약속=%s 응답할 신청=%s 열림=%s", hasAppointment, hasRespondable, isOpen)
                .isEqualTo(card)
            // 카드에 가려진 값도 그대로 나간다. 클라이언트가 다른 영역에 쓸 수 있다.
            assertThat(home.upcomingAppointmentCount).isEqualTo(if (hasAppointment) 1L else 0L)
            assertThat(home.respondableRequestCount).isEqualTo(if (hasRespondable) 1L else 0L)
            assertThat(home.isOpen).isEqualTo(isOpen)
        }
    }

    @Test
    fun `내가 보내고 응답을 기다리는 신청은 카드 유형에도 응답할 신청 수에도 들어가지 않는다`() {
        fixture.pending(requesterId = 1, receiverId = 2)
        fixture.pending(requesterId = 1, receiverId = 3)

        val home = home()

        assertThat(home.cardType).isEqualTo(REQUEST_GUIDE)
        assertThat(home.respondableRequestCount).isZero()
        assertThat(home.respondableRequestId).isNull()
        // 받은 회원에게는 응답할 신청이다.
        assertThat(home(other).cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(home(other).respondableRequestCount).isEqualTo(1)
    }

    // ── 열어두기 ────────────────────────────────────────────────────────────────

    @Test
    fun `열어두기는 현재 기수의 내 설정이고 저장한 적이 없거나 닫았으면 열기 안내가 나간다`() {
        val neverSaved = fixture.deeper(11, open = null)
        val closed = fixture.deeper(12, open = false)
        val previousOnly = fixture.deeper(13, open = null)
        // 이전 기수에서 열어 둔 설정은 현재 기수에 적용되지 않는다.
        fixture.requests.deepers.setting(previousOnly, PREVIOUS_COHORT, open = true)

        listOf(neverSaved, closed, previousOnly).forEach { memberId ->
            val home = home(memberId)
            assertThat(home.isOpen).describedAs("회원 %s", memberId.value).isFalse()
            assertThat(home.cardType).describedAs("회원 %s", memberId.value).isEqualTo(OPEN_GUIDE)
        }
        assertThat(home().isOpen).isTrue()
    }

    @Test
    fun `설정은 열려 있어도 현재 기수 활동 회원이 아니면 닫힌 것으로 나간다`() {
        // 커피챗 설정 조회(isOpen)의 기준을 그대로 쓴다: 현재 기수 활동 회원이면서 설정이 열려 있어야 한다.
        fixture.requests.deepers.loseEligibility(me)

        val home = home()

        assertThat(home.isOpen).isFalse()
        assertThat(home.cardType).isEqualTo(OPEN_GUIDE)
    }

    // ── 다가오는 확정 약속 ─────────────────────────────────────────────────────────

    @Test
    fun `다가오는 확정 약속은 보낸 것과 받은 것을 시작 시각이 이른 순으로 주고 카드에 필요한 값을 담는다`() {
        // 판정 시각은 한국 시간 12월 29일 12:00 이다.
        val later = fixture.confirmed(requesterId = 1, receiverId = 2, startAt = kst("2027-01-01T19:00:00+09:00"))
        val sooner = fixture.confirmed(requesterId = 3, receiverId = 1, startAt = kst("2026-12-29T23:30:00+09:00"))

        val home = home()

        assertThat(home.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(home.upcomingAppointmentCount).isEqualTo(2)
        assertThat(home.upcomingAppointments.map { it.requestId }).containsExactly(sooner, later)
        val first = home.upcomingAppointments[0]
        assertThat(first.confirmedStartAt).isEqualTo(kst("2026-12-29T23:30:00+09:00"))
        assertThat(first.dDay).isZero()
        assertThat(first.counterpart).isEqualTo(CoffeeChatHomeCounterpartResponse(3, "디퍼3", MemberPart.WEB, 7))
        assertThat(first.place).isEqualTo(CoffeeChatRequestPlaceResponse(PLACE_NAME, PLACE_ADDRESS, PLACE_MAP_URL))
        assertThat(first.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        val second = home.upcomingAppointments[1]
        assertThat(second.dDay).isEqualTo(3)
        assertThat(second.counterpart).isEqualTo(CoffeeChatHomeCounterpartResponse(2, "디퍼2", MemberPart.DESIGN, 3))
        // 상대의 팀은 현재 활성 기수에서 한 번에 읽는다.
        assertThat(fixture.myRequests.teamCounterpartQueries).containsExactly(setOf(3L, 2L) to COHORT)
    }

    @Test
    fun `다가오는 확정 약속은 가까운 순으로 다섯 건까지만 싣고 전체 건수는 따로 준다`() {
        // 시작 시각이 늦은 것부터 넣어 ID 순서와 시작 시각 순서를 다르게 한다.
        val ids =
            (7 downTo 1).associateWith { day ->
                fixture.confirmed(requesterId = 1, receiverId = (day + 1).toLong(), startAt = NOW.plus(Duration.ofDays(day.toLong())))
            }

        val home = home()

        assertThat(home.upcomingAppointmentCount).isEqualTo(7)
        assertThat(home.upcomingAppointments).hasSize(5)
        assertThat(home.upcomingAppointments.map { it.requestId }).containsExactly(ids[1], ids[2], ids[3], ids[4], ids[5])
        assertThat(home.upcomingAppointments.map { it.dDay }).containsExactly(1, 2, 3, 4, 5)
        assertThat(fixture.myRequests.calls.single { it.query == "upcoming" }.limit).isEqualTo(5)
    }

    @Test
    fun `정확히 다섯 건이면 모두 싣고 여섯 건째부터 건수만 늘어난다`() {
        (1..5).forEach { fixture.confirmed(1, (it + 1).toLong(), NOW.plus(Duration.ofDays(it.toLong()))) }
        assertThat(home().upcomingAppointments).hasSize(5)
        assertThat(home().upcomingAppointmentCount).isEqualTo(5)

        val sixth = fixture.confirmed(1, 7, NOW.plus(Duration.ofDays(6)))

        assertThat(home().upcomingAppointments).hasSize(5)
        assertThat(home().upcomingAppointments.map { it.requestId }).doesNotContain(sixth)
        assertThat(home().upcomingAppointmentCount).isEqualTo(6)
    }

    @Test
    fun `시작 시각이 같은 약속은 신청 ID 가 작은 순이다`() {
        val startAt = NOW.plus(Duration.ofDays(2))
        val first = fixture.confirmed(requesterId = 1, receiverId = 2, startAt = startAt)
        val second = fixture.confirmed(requesterId = 3, receiverId = 1, startAt = startAt)

        assertThat(home().upcomingAppointments.map { it.requestId }).containsExactly(first, second)
    }

    @Test
    fun `약속 시작 시각이 된 순간 그 약속은 홈에서 빠지고 다음 카드로 넘어간다`() {
        val startAt = NOW.plus(Duration.ofHours(2))
        val appointment = fixture.confirmed(requesterId = 2, receiverId = 1, startAt = startAt)
        val respondable = fixture.pending(requesterId = 3, receiverId = 1)

        // 시작 1마이크로초 전까지는 예정이다.
        fixture.mutableClock.now = startAt.minusNanos(1_000)
        val before = home()
        assertThat(before.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(before.upcomingAppointmentCount).isEqualTo(1)
        assertThat(before.upcomingAppointments.single().requestId).isEqualTo(appointment)
        assertThat(before.upcomingAppointments.single().dDay).isZero()

        // 시작 시각과 같아지면 빠진다(내 커피챗의 예정 목록과 같은 경계).
        fixture.mutableClock.now = startAt
        val at = home()
        assertThat(at.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(at.upcomingAppointmentCount).isZero()
        assertThat(at.upcomingAppointments).isEmpty()
        assertThat(at.respondableRequestId).isEqualTo(respondable)

        fixture.mutableClock.now = startAt.plusNanos(1_000)
        assertThat(home().cardType).isEqualTo(RESPONSE_NEEDED)
    }

    @Test
    fun `홈의 예정 건수는 같은 시각의 내 커피챗 예정 목록 건수와 같다`() {
        val startAts = listOf(1L, 30L, 60L, 90L, 120L, 150L, 180L).map { NOW.plus(Duration.ofMinutes(it)) }
        startAts.forEachIndexed { index, startAt -> fixture.confirmed(1, (index + 2).toLong(), startAt) }
        // 지난 약속과 확정이 아닌 신청은 어느 쪽에도 들어가지 않는다.
        fixture.confirmed(requesterId = 2, receiverId = 1, startAt = NOW.minus(Duration.ofDays(1)))
        fixture.pending(requesterId = 3, receiverId = 1)

        // 약속이 하나씩 지나가는 경계마다 두 조회가 같은 건수를 준다.
        (listOf(NOW) + startAts + startAts.map { it.minusNanos(1_000) }).forEach { at ->
            fixture.mutableClock.now = at
            val home = home()
            val list = fixture.lists.getUpcomingAppointments(me, null, 20)
            assertThat(home.upcomingAppointmentCount).describedAs("판정 시각 %s", at).isEqualTo(list.totalCount)
            assertThat(home.upcomingAppointments.map { it.requestId })
                .describedAs("판정 시각 %s", at)
                .isEqualTo(list.appointments.take(5).map { it.requestId })
        }
    }

    @Test
    fun `상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 확정 약속은 남는다`() {
        fixture.requests.memberRow(21, status = MemberStatus.WITHDRAWN, deletedAt = NOW.minusSeconds(60), part = MemberPart.IOS)
        val withWithdrawn = fixture.confirmed(requesterId = 21, receiverId = 1, startAt = NOW.plus(Duration.ofDays(1)))
        val withInactive = fixture.confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofDays(2)))
        fixture.requests.deepers.loseEligibility(other)
        fixture.teamNumbers.remove(2L to COHORT)

        val home = home()

        assertThat(home.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(home.upcomingAppointmentCount).isEqualTo(2)
        assertThat(home.upcomingAppointments.map { it.requestId }).containsExactly(withWithdrawn, withInactive)
        assertThat(home.upcomingAppointments.map { it.counterpart })
            .containsExactly(
                CoffeeChatHomeCounterpartResponse(21, "디퍼21", MemberPart.IOS, null),
                CoffeeChatHomeCounterpartResponse(2, "디퍼2", MemberPart.DESIGN, null),
            )
    }

    @Test
    fun `다가오는 약속이 없으면 신청 내용과 상대와 팀은 읽지 않는다`() {
        fixture.pending(requesterId = 2, receiverId = 1)
        fixture.requests.requests.bulkQueries.clear()

        home()

        assertThat(fixture.myRequests.calls.map { it.query }).containsExactly("upcomingCount", "respondable")
        assertThat(fixture.requests.requests.bulkQueries).isEmpty()
        assertThat(fixture.myRequests.teamCounterpartQueries).isEmpty()
    }

    // ── 응답할 받은 신청 ──────────────────────────────────────────────────────────

    @Test
    fun `응답할 받은 신청이 한 건이면 그 신청 ID 를 주고 두 건 이상이면 건수만 준다`() {
        val first = fixture.pending(requesterId = 2, receiverId = 1)

        val one = home()
        assertThat(one.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(one.respondableRequestCount).isEqualTo(1)
        assertThat(one.respondableRequestId).isEqualTo(first)

        fixture.pending(requesterId = 3, receiverId = 1)

        val two = home()
        assertThat(two.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(two.respondableRequestCount).isEqualTo(2)
        assertThat(two.respondableRequestId).isNull()
    }

    @Test
    fun `응답 기한이 된 순간 그 신청은 응답할 신청에서 빠진다`() {
        val dueAt = NOW.plus(Duration.ofHours(1))
        val request = fixture.pending(requesterId = 2, receiverId = 1, requestedAt = dueAt.minus(CoffeeChatRequest.RESPONSE_PERIOD))

        fixture.mutableClock.now = dueAt.minusNanos(1_000)
        assertThat(home().respondableRequestCount).isEqualTo(1)
        assertThat(home().respondableRequestId).isEqualTo(request)
        assertThat(home().cardType).isEqualTo(RESPONSE_NEEDED)

        // 저장된 상태는 아직 대기지만 기한과 같은 시각부터 만료다.
        fixture.mutableClock.now = dueAt
        assertThat(fixture.requests.requests.get(CoffeeChatRequestId(request)).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(home().respondableRequestCount).isZero()
        assertThat(home().respondableRequestId).isNull()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)
    }

    @Test
    fun `거절하거나 철회된 신청은 응답할 신청에서 빠진다`() {
        val toReject = fixture.pending(requesterId = 2, receiverId = 1)
        val toWithdraw = fixture.pending(requesterId = 3, receiverId = 1)
        assertThat(home().respondableRequestCount).isEqualTo(2)

        fixture.requests.responseService.reject(
            me,
            CoffeeChatRequestId(toReject),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.SCHEDULE_MISMATCH, detail = null),
        )
        assertThat(home().respondableRequestCount).isEqualTo(1)
        assertThat(home().respondableRequestId).isEqualTo(toWithdraw)

        fixture.requests.responseService.withdraw(third, CoffeeChatRequestId(toWithdraw))
        assertThat(home().respondableRequestCount).isZero()
        assertThat(home().respondableRequestId).isNull()
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)
    }

    @Test
    fun `받은 신청을 수락하면 응답할 신청 카드에서 확정 약속 카드로 바뀐다`() {
        val created = fixture.requests.commandService.create(other, body(receiverMemberId = 1)).response
        val before = home()
        assertThat(before.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(before.respondableRequestId).isEqualTo(created.requestId)

        fixture.requests.responseService.accept(me, CoffeeChatRequestId(created.requestId), CoffeeChatRequestAcceptRequest(MONDAY_19))

        listOf(me, other).forEach { memberId ->
            val after = home(memberId)
            assertThat(after.cardType).isEqualTo(UPCOMING_APPOINTMENT)
            assertThat(after.respondableRequestCount).isZero()
            assertThat(after.upcomingAppointmentCount).isEqualTo(1)
            assertThat(after.upcomingAppointments.single().requestId).isEqualTo(created.requestId)
            assertThat(after.upcomingAppointments.single().confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
            assertThat(after.upcomingAppointments.single().openChatUrl).isEqualTo(OPEN_CHAT_URL)
        }
        assertThat(home().upcomingAppointments.single().counterpart.memberId).isEqualTo(2L)
        assertThat(home(other).upcomingAppointments.single().counterpart.memberId).isEqualTo(1L)
    }

    @Test
    fun `응답할 회원은 신청을 받은 방향이 아니라 지금 회차의 응답자로 가린다`() {
        // 내가 보낸 신청에 상대가 다른 일정을 되제안해 2회차가 됐다. 지금 응답할 회원은 나다.
        val mineToAnswer = fixture.counterProposed(requesterId = 1, receiverId = 2)
        // 내가 받은 신청에 내가 되제안했다. 지금 응답할 회원은 상대다.
        fixture.counterProposed(requesterId = 3, receiverId = 1)

        val home = home()

        assertThat(home.respondableRequestCount).isEqualTo(1)
        assertThat(home.respondableRequestId).isEqualTo(mineToAnswer)
        assertThat(home.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(home(third).respondableRequestCount).isEqualTo(1)
        assertThat(home(other).respondableRequestCount).isZero()
    }

    // ── 미읽음 알림 ──────────────────────────────────────────────────────────────

    @Test
    fun `읽지 않은 알림이 하나라도 있으면 탭과 무관하게 미읽음이고 읽으면 사라진다`() {
        assertThat(home().hasUnreadNotification).isFalse()

        fixture.unreadNotification(recipientId = 1, occurredAt = NOW.minusSeconds(10), type = TestInboxNotificationType.GATHERING_INVITED)

        assertThat(home().hasUnreadNotification).isTrue()
        // 미읽음 여부는 카드 유형을 바꾸지 않는다.
        assertThat(home().cardType).isEqualTo(REQUEST_GUIDE)

        val notification = fixture.requests.inbox.all().single()
        fixture.requests.inbox.markAsRead(notification.id, me, InboxNotification.visibleFrom(NOW), NOW)

        assertThat(home().hasUnreadNotification).isFalse()
    }

    @Test
    fun `보관 기간이 지난 알림은 읽지 않았어도 미읽음으로 세지 않는다`() {
        val occurredAt = NOW.minusSeconds(10)
        fixture.unreadNotification(recipientId = 1, occurredAt = occurredAt)

        // 알림함이 알림을 보여 주는 마지막 순간과 그 직후(알림함 미읽음 조회와 같은 경계)
        fixture.mutableClock.now = occurredAt.plus(InboxNotification.RETENTION)
        assertThat(home().hasUnreadNotification).isTrue()

        fixture.mutableClock.now = occurredAt.plus(InboxNotification.RETENTION).plusNanos(1_000)
        assertThat(home().hasUnreadNotification).isFalse()
    }

    // ── 다른 회원의 값 ────────────────────────────────────────────────────────────

    @Test
    fun `다른 회원의 약속과 신청과 알림과 설정은 내 홈에 섞이지 않는다`() {
        val closedMe = fixture.deeper(31, open = false)
        fixture.confirmed(requesterId = 2, receiverId = 3, startAt = NOW.plus(Duration.ofDays(1)))
        fixture.pending(requesterId = 4, receiverId = 2)
        fixture.pending(requesterId = 5, receiverId = 3)
        fixture.unreadNotification(recipientId = 2, occurredAt = NOW.minusSeconds(10))
        fixture.banners.result = listOf(CoffeeChatHomeTestFixture.banner(1))

        val home = home(closedMe)

        assertThat(home)
            .usingRecursiveComparison()
            .isEqualTo(
                CoffeeChatHomeResponse(
                    cardType = OPEN_GUIDE,
                    upcomingAppointmentCount = 0,
                    upcomingAppointments = emptyList(),
                    respondableRequestCount = 0,
                    respondableRequestId = null,
                    isOpen = false,
                    hasUnreadNotification = false,
                    banners = listOf(CoffeeChatBannerResponse.from(CoffeeChatHomeTestFixture.banner(1))),
                ),
            )
        // 다른 회원에게는 각자의 값이 나간다.
        assertThat(home(other).cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(home(other).respondableRequestCount).isEqualTo(1)
        assertThat(home(other).hasUnreadNotification).isTrue()
        assertThat(home(other).isOpen).isTrue()
    }

    // ── 배너와 판정 시각 ───────────────────────────────────────────────────────────

    @Test
    fun `노출 중인 배너는 배너 조회가 준 순서 그대로 싣고 카드 유형을 바꾸지 않는다`() {
        val banners = listOf(3L, 1L, 2L).map(CoffeeChatHomeTestFixture::banner)
        fixture.banners.result = banners

        val home = home()

        assertThat(home.banners).usingRecursiveComparison().isEqualTo(banners.map(CoffeeChatBannerResponse::from))
        assertThat(home.banners.map { it.bannerId }).containsExactly(3L, 1L, 2L)
        assertThat(home.cardType).isEqualTo(REQUEST_GUIDE)
        assertThat(fixture.banners.calls).containsExactly(me to NOW)
    }

    @Test
    fun `한 응답의 모든 값은 요청마다 한 번 읽은 같은 판정 시각으로 계산한다`() {
        // 읽을 때마다 하루씩 흐르는 시계. 시각을 여러 번 읽으면 조회마다 다른 값이 넘어간다.
        val ticking = TickingClock(NOW, Duration.ofDays(1))
        val each = CoffeeChatHomeTestFixture(clock = ticking)
        each.deeper(1)
        each.deeper(2)
        each.deeper(3)
        each.confirmed(requesterId = 1, receiverId = 2, startAt = NOW.plus(Duration.ofHours(6)))
        each.pending(requesterId = 3, receiverId = 1)

        val home = each.service.getHome(MemberId(1))

        assertThat(ticking.reads).isEqualTo(1)
        assertThat(each.myRequests.calls.map { it.query }).containsExactly("upcomingCount", "upcoming", "respondable")
        assertThat(each.myRequests.calls.map { it.at }).containsOnly(NOW)
        assertThat(each.banners.calls).containsExactly(MemberId(1) to NOW)
        assertThat(home.upcomingAppointmentCount).isEqualTo(1)
        assertThat(home.upcomingAppointments.single().dDay).isZero()
        assertThat(home.respondableRequestCount).isEqualTo(1)
    }

    private fun home(memberId: MemberId = me): CoffeeChatHomeResponse = fixture.service.getHome(memberId)

    private fun kst(text: String): Instant = OffsetDateTime.parse(text).toInstant()

    /** 읽을 때마다 [step] 만큼 흐르는 시계. */
    private class TickingClock(
        private var next: Instant,
        private val step: Duration,
    ) : Clock() {
        var reads = 0
            private set

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant {
            reads++
            return next.also { next = it.plus(step) }
        }
    }
}
