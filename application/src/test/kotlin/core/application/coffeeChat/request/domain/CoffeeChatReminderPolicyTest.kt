package core.application.coffeeChat.request.domain

import core.application.support.CoffeeChatRequestTestFixture
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 무응답 안내·콕 찌르기·자동 리마인드·만남 리마인드의 시각 경계. */
class CoffeeChatReminderPolicyTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val requester = MemberId(1)
    private val receiver = MemberId(2)

    @Test
    fun `무응답 안내는 신청 후 정확히 24시간이 된 순간부터 보낸다`() {
        val request = pending()

        assertThat(CoffeeChatReminderPolicy.noResponseNoticeAt(request)).isEqualTo(REQUESTED_AT.plus(Duration.ofHours(24)))
        assertThat(CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, hours(24).minus(MICRO))).isFalse()
        assertThat(CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, hours(24))).isTrue()
        assertThat(CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, DUE_AT.minus(MICRO))).isTrue()
        // 응답 기한이 된 순간부터는 만료라 안내하지 않는다.
        assertThat(CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, DUE_AT)).isFalse()
    }

    @Test
    fun `응답이 끝난 신청은 무응답 안내와 자동 리마인드 대상이 아니다`() {
        listOf(
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.WITHDRAWN,
            CoffeeChatRequestStatus.EXPIRED,
        ).forEach { status ->
            val request = fixture.existingRequest(1, 2, status = status, requestedAt = REQUESTED_AT)

            assertThat(CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, hours(72))).describedAs("$status").isFalse()
            assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, null, hours(72))).describedAs("$status").isFalse()
            assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, hours(72), alreadyNudged = false)).describedAs("$status").isFalse()
        }
    }

    @Test
    fun `콕 찌르기는 신청한 회원이 신청 후 정확히 48시간이 된 순간부터 한 번 할 수 있다`() {
        val request = pending()

        assertThat(CoffeeChatReminderPolicy.nudgeAvailableAt(request)).isEqualTo(REQUESTED_AT.plus(Duration.ofHours(48)))
        assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, hours(48).minus(MICRO), alreadyNudged = false)).isFalse()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, hours(48), alreadyNudged = false)).isTrue()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, hours(48), alreadyNudged = true)).isFalse()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, receiver, hours(48), alreadyNudged = false)).isFalse()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, MemberId(3), hours(48), alreadyNudged = false)).isFalse()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, DUE_AT.minus(MICRO), alreadyNudged = false)).isTrue()
        assertThat(CoffeeChatReminderPolicy.canNudge(request, requester, DUE_AT, alreadyNudged = false)).isFalse()
    }

    @Test
    fun `행동 목록은 상태로 정해지는 행동 뒤에 콕 찌르기를 더한다`() {
        val request = pending()

        assertThat(CoffeeChatReminderPolicy.availableActions(request, requester, hours(47), alreadyNudged = false))
            .containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(CoffeeChatReminderPolicy.availableActions(request, requester, hours(48), alreadyNudged = false))
            .containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertThat(CoffeeChatReminderPolicy.availableActions(request, requester, hours(48), alreadyNudged = true))
            .containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(CoffeeChatReminderPolicy.availableActions(request, receiver, hours(48), alreadyNudged = false))
            .containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(CoffeeChatReminderPolicy.availableActions(request, MemberId(3), hours(48), alreadyNudged = false)).isEmpty()
        assertThat(CoffeeChatReminderPolicy.availableActions(request, requester, DUE_AT, alreadyNudged = false)).isEmpty()
    }

    @Test
    fun `자동 리마인드는 신청 후 정확히 48시간이 된 순간부터 보낸다`() {
        val request = pending()

        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, null, hours(48).minus(MICRO))).isFalse()
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, null, hours(48))).isTrue()
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, null, DUE_AT.minus(MICRO))).isTrue()
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, null, DUE_AT)).isFalse()
    }

    @Test
    fun `직접 찌른 뒤 24시간 동안은 자동 리마인드를 보내지 않고 정확히 24시간이 된 순간부터 보낸다`() {
        val request = pending()
        val nudgedAt = hours(50)

        assertThat(CoffeeChatReminderPolicy.responseReminderAt(request, nudgedAt)).isEqualTo(hours(74))
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, nudgedAt, hours(50))).isFalse()
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, nudgedAt, hours(74).minus(MICRO))).isFalse()
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, nudgedAt, hours(74))).isTrue()
        // 찌른 지 24시간이 지나기 전에 기한이 오면 자동 리마인드는 끝내 나가지 않는다.
        val lateNudge = DUE_AT.minus(Duration.ofHours(1))
        assertThat(CoffeeChatReminderPolicy.isResponseReminderDue(request, lateNudge, DUE_AT.minus(MICRO))).isFalse()
    }

    @Test
    fun `전날 리마인드는 약속 날짜의 하루 전 20시 KST 이고 약속 날짜가 시작되면 의미를 잃는다`() {
        // 2027-01-04(월) 19:00 KST
        val startAt = Instant.parse("2027-01-04T10:00:00Z")

        assertThat(CoffeeChatReminderPolicy.meetingReminderAt(CoffeeChatReminderKind.MEETING_EVE, startAt))
            .isEqualTo(Instant.parse("2027-01-03T11:00:00Z"))
        assertThat(CoffeeChatReminderPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.MEETING_EVE, startAt))
            .isEqualTo(Instant.parse("2027-01-03T15:00:00Z"))
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T10:59:59.999999Z")).isFalse()
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T11:00:00Z")).isTrue()
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T14:59:59.999999Z")).isTrue()
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T15:00:00Z")).isFalse()
    }

    @Test
    fun `당일 리마인드는 약속 정확히 2시간 전부터 약속 시작 전까지 보낸다`() {
        val startAt = Instant.parse("2027-01-04T10:00:00Z")

        assertThat(CoffeeChatReminderPolicy.meetingReminderAt(CoffeeChatReminderKind.MEETING_DAY, startAt))
            .isEqualTo(Instant.parse("2027-01-04T08:00:00Z"))
        assertThat(CoffeeChatReminderPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.MEETING_DAY, startAt)).isEqualTo(startAt)
        assertThat(due(CoffeeChatReminderKind.MEETING_DAY, startAt, "2027-01-04T07:59:59.999999Z")).isFalse()
        assertThat(due(CoffeeChatReminderKind.MEETING_DAY, startAt, "2027-01-04T08:00:00Z")).isTrue()
        assertThat(due(CoffeeChatReminderKind.MEETING_DAY, startAt, "2027-01-04T09:59:59.999999Z")).isTrue()
        assertThat(due(CoffeeChatReminderKind.MEETING_DAY, startAt, "2027-01-04T10:00:00Z")).isFalse()
    }

    @Test
    fun `자정 직후의 약속은 전날 리마인드가 당일 리마인드 시각까지만 유효하다`() {
        // 2027-01-04(월) 00:30 KST. 전날 20시는 4시간 30분 전, 당일 리마인드는 전날 22:30 이다.
        val startAt = Instant.parse("2027-01-03T15:30:00Z")

        assertThat(CoffeeChatReminderPolicy.meetingReminderAt(CoffeeChatReminderKind.MEETING_EVE, startAt))
            .isEqualTo(Instant.parse("2027-01-03T11:00:00Z"))
        assertThat(CoffeeChatReminderPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.MEETING_EVE, startAt))
            .isEqualTo(Instant.parse("2027-01-03T13:30:00Z"))
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T13:29:59Z")).isTrue()
        // 당일 리마인드 시각부터는 전날 리마인드를 보내지 않아 두 알림이 한 번에 나가지 않는다.
        assertThat(due(CoffeeChatReminderKind.MEETING_EVE, startAt, "2027-01-03T13:30:00Z")).isFalse()
        assertThat(due(CoffeeChatReminderKind.MEETING_DAY, startAt, "2027-01-03T13:30:00Z")).isTrue()
    }

    @Test
    fun `전날 20시는 약속보다 최대 28시간 앞이라 그만큼 앞의 약속까지 대상으로 본다`() {
        // 2027-01-04(월) 23:30 KST
        val startAt = Instant.parse("2027-01-04T14:30:00Z")
        val eveAt = CoffeeChatReminderPolicy.meetingReminderAt(CoffeeChatReminderKind.MEETING_EVE, startAt)

        assertThat(Duration.between(eveAt, startAt)).isEqualTo(Duration.ofHours(27).plusMinutes(30))
        assertThat(Duration.between(eveAt, startAt)).isLessThanOrEqualTo(CoffeeChatReminderPolicy.MEETING_LOOKAHEAD)
    }

    @Test
    fun `확정한 시각에 이미 지났거나 그 순간인 리마인드는 보내지 않는다`() {
        val startAt = Instant.parse("2027-01-04T10:00:00Z")
        val eveAt = Instant.parse("2027-01-03T11:00:00Z")
        val now = Instant.parse("2027-01-03T12:00:00Z")

        assertThat(CoffeeChatReminderPolicy.isMeetingReminderDue(CoffeeChatReminderKind.MEETING_EVE, startAt, eveAt.minus(MICRO), now)).isTrue()
        assertThat(CoffeeChatReminderPolicy.isMeetingReminderDue(CoffeeChatReminderKind.MEETING_EVE, startAt, eveAt, now)).isFalse()
        assertThat(CoffeeChatReminderPolicy.isMeetingReminderDue(CoffeeChatReminderKind.MEETING_EVE, startAt, eveAt.plusSeconds(60), now)).isFalse()
        // 전날 20시 뒤에 확정했어도 당일 리마인드는 보낸다.
        val dayNow = Instant.parse("2027-01-04T08:00:00Z")
        assertThat(CoffeeChatReminderPolicy.isMeetingReminderDue(CoffeeChatReminderKind.MEETING_DAY, startAt, eveAt.plusSeconds(60), dayNow)).isTrue()
        // 약속 2시간 전보다 늦게 확정했으면 당일 리마인드도 없다.
        assertThat(
            CoffeeChatReminderPolicy.isMeetingReminderDue(
                CoffeeChatReminderKind.MEETING_DAY,
                startAt,
                Instant.parse("2027-01-04T08:30:00Z"),
                Instant.parse("2027-01-04T09:00:00Z"),
            ),
        ).isFalse()
    }

    @Test
    fun `만남 리마인드가 아닌 종류로 시각을 물으면 예외다`() {
        assertThatThrownBy { CoffeeChatReminderPolicy.meetingReminderAt(CoffeeChatReminderKind.NUDGE, REQUESTED_AT) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { CoffeeChatReminderPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.RESPONSE_REMINDER, REQUESTED_AT) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun pending(): CoffeeChatRequest = fixture.existingRequest(1, 2, requestedAt = REQUESTED_AT)

    /** 확정은 오래전에 했다고 보고 시각 경계만 본다. */
    private fun due(
        kind: CoffeeChatReminderKind,
        startAt: Instant,
        now: String,
    ): Boolean = CoffeeChatReminderPolicy.isMeetingReminderDue(kind, startAt, REQUESTED_AT, Instant.parse(now))

    private fun hours(hours: Long): Instant = REQUESTED_AT.plus(Duration.ofHours(hours))

    private companion object {
        val REQUESTED_AT: Instant = CoffeeChatRequestTestFixture.NOW
        val DUE_AT: Instant = REQUESTED_AT.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        val MICRO: Duration = Duration.of(1, ChronoUnit.MICROS)
    }
}
