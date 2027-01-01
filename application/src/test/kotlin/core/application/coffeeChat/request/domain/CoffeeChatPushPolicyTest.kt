package core.application.coffeeChat.request.domain

import core.application.support.CoffeeChatRequestTestFixture
import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.notification.CoffeeChatPushPolicy
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** OS 푸시의 유효 시각과 발송 직전 재검사 기준. */
class CoffeeChatPushPolicyTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val requester = MemberId(1)
    private val receiver = MemberId(2)
    private val stranger = MemberId(3)

    @Test
    fun `유효 시각은 신청에 저장된 값에서 계산한다`() {
        val pending = request(CoffeeChatRequestStatus.PENDING)
        val confirmed = request(CoffeeChatRequestStatus.CONFIRMED, statusChangedAt = NOW.plusSeconds(3600))
        val rejected = request(CoffeeChatRequestStatus.REJECTED, statusChangedAt = NOW.plusSeconds(3600))

        assertThat(CoffeeChatPushPolicy.receivedValidUntil(pending)).isEqualTo(DUE_AT)
        assertThat(CoffeeChatPushPolicy.responseReminderValidUntil(pending)).isEqualTo(DUE_AT)
        assertThat(CoffeeChatPushPolicy.expiredValidUntil(pending)).isEqualTo(DUE_AT.plus(Duration.ofHours(24)))
        assertThat(CoffeeChatPushPolicy.confirmedValidUntil(confirmed)).isEqualTo(START_AT)
        assertThat(CoffeeChatPushPolicy.rejectedValidUntil(rejected)).isEqualTo(NOW.plusSeconds(3600).plus(Duration.ofHours(24)))
        assertThat(CoffeeChatPushPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.MEETING_EVE, confirmed))
            .isEqualTo(Instant.parse("2027-01-03T15:00:00Z"))
        assertThat(CoffeeChatPushPolicy.meetingReminderValidUntil(CoffeeChatReminderKind.MEETING_DAY, confirmed)).isEqualTo(START_AT)
    }

    @Test
    fun `신청 도착 푸시는 아직 응답을 기다리는 신청의 받은 회원에게만 보낸다`() {
        val type = CoffeeChatNotificationType.REQUEST_RECEIVED.code

        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), receiver, NOW)).isTrue()
        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), receiver, DUE_AT.minusSeconds(1))).isTrue()
        // 기한이 지났으면 저장된 상태가 아직 대기여도 보내지 않는다.
        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), receiver, DUE_AT)).isFalse()
        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), requester, NOW)).isFalse()
        closed().forEach { status ->
            assertThat(CoffeeChatPushPolicy.canSend(type, request(status), receiver, NOW)).describedAs("$status").isFalse()
        }
    }

    @Test
    fun `자동 응답 리마인드 푸시는 아직 응답을 기다리는 신청의 응답자에게만 보낸다`() {
        val type = CoffeeChatNotificationType.REQUEST_RESPONSE_REMINDER.code

        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), receiver, NOW)).isTrue()
        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), requester, NOW)).isFalse()
        assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.PENDING), receiver, DUE_AT)).isFalse()
        closed().forEach { status ->
            assertThat(CoffeeChatPushPolicy.canSend(type, request(status), receiver, NOW)).describedAs("$status").isFalse()
        }
    }

    @Test
    fun `확정과 만남 리마인드 푸시는 지금도 확정 상태일 때만 보낸다`() {
        listOf(
            CoffeeChatNotificationType.REQUEST_CONFIRMED,
            CoffeeChatNotificationType.MEETING_EVE_REMINDER,
            CoffeeChatNotificationType.MEETING_DAY_REMINDER,
        ).forEach { type ->
            assertThat(CoffeeChatPushPolicy.canSend(type.code, request(CoffeeChatRequestStatus.CONFIRMED), requester, NOW)).describedAs("$type").isTrue()
            assertThat(CoffeeChatPushPolicy.canSend(type.code, request(CoffeeChatRequestStatus.CONFIRMED), receiver, NOW)).describedAs("$type").isTrue()
            CoffeeChatRequestStatus.entries.filter { it != CoffeeChatRequestStatus.CONFIRMED }.forEach { status ->
                assertThat(CoffeeChatPushPolicy.canSend(type.code, request(status), receiver, NOW)).describedAs("$type $status").isFalse()
            }
        }
    }

    @Test
    fun `거절과 만료 푸시는 그 상태일 때만 보낸다`() {
        val rejected = CoffeeChatNotificationType.REQUEST_REJECTED.code
        val expired = CoffeeChatNotificationType.REQUEST_EXPIRED.code

        assertThat(CoffeeChatPushPolicy.canSend(rejected, request(CoffeeChatRequestStatus.REJECTED), requester, NOW)).isTrue()
        assertThat(CoffeeChatPushPolicy.canSend(rejected, request(CoffeeChatRequestStatus.PENDING), requester, NOW)).isFalse()
        assertThat(CoffeeChatPushPolicy.canSend(expired, request(CoffeeChatRequestStatus.EXPIRED), requester, NOW)).isTrue()
        // 기한이 지난 대기 신청은 화면에는 만료로 보이지만 만료 알림은 상태를 바꾼 뒤에만 생기므로 저장된 상태로 본다.
        assertThat(CoffeeChatPushPolicy.canSend(expired, request(CoffeeChatRequestStatus.PENDING), requester, DUE_AT)).isFalse()
        assertThat(CoffeeChatPushPolicy.canSend(expired, request(CoffeeChatRequestStatus.REJECTED), requester, NOW)).isFalse()
    }

    @Test
    fun `당사자가 아닌 회원에게는 어떤 유형도 보내지 않는다`() {
        CoffeeChatNotificationType.entries.forEach { type ->
            CoffeeChatRequestStatus.entries.forEach { status ->
                assertThat(CoffeeChatPushPolicy.canSend(type.code, request(status), stranger, NOW)).describedAs("$type $status").isFalse()
            }
        }
    }

    @Test
    fun `푸시를 붙이지 않는 유형과 모르는 유형은 막지 않는다`() {
        listOf("REQUEST_SENT", "REQUEST_VIEWED", "REQUEST_WITHDRAWN", "REQUEST_NO_RESPONSE", "REQUEST_NUDGED", "SOMETHING_NEW").forEach { type ->
            assertThat(CoffeeChatPushPolicy.canSend(type, request(CoffeeChatRequestStatus.REJECTED), requester, NOW)).describedAs(type).isTrue()
        }
    }

    private fun closed() = CoffeeChatRequestStatus.entries.filter { it != CoffeeChatRequestStatus.PENDING }

    private fun request(
        status: CoffeeChatRequestStatus,
        statusChangedAt: Instant = NOW,
    ): CoffeeChatRequest = fixture.existingRequest(1, 2, status = status, requestedAt = NOW, statusChangedAt = statusChangedAt)

    private companion object {
        val NOW: Instant = CoffeeChatRequestTestFixture.NOW
        val DUE_AT: Instant = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        val START_AT: Instant = CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT
    }
}
