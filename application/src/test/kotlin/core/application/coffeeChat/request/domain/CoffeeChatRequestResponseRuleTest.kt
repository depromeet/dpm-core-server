package core.application.coffeeChat.request.domain

import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.SECOND_PROPOSED_AT
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Instant

/** 신청 객체가 판정하는 당사자·방향·응답 차례·가능한 행동·링크 노출·상태 전이. */
class CoffeeChatRequestResponseRuleTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val requester = MemberId(1)
    private val receiver = MemberId(2)
    private val stranger = MemberId(3)

    @Test
    fun `당사자는 신청자와 받은 회원뿐이고 방향은 처음 신청한 쪽 기준이다`() {
        val request = request()

        assertThat(request.isParty(requester)).isTrue()
        assertThat(request.isParty(receiver)).isTrue()
        assertThat(request.isParty(stranger)).isFalse()
        assertThat(request.directionFor(requester)).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(request.directionFor(receiver)).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(request.counterpartOf(requester)).isEqualTo(receiver)
        assertThat(request.counterpartOf(receiver)).isEqualTo(requester)
        assertThat(catchThrowable { request.directionFor(stranger) }).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(catchThrowable { request.counterpartOf(stranger) }).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `최초 회차의 응답자는 받은 회원이다`() {
        val request = request()

        assertThat(request.isCurrentResponder(receiver)).isTrue()
        assertThat(request.isCurrentResponder(requester)).isFalse()
        assertThat(request.isCurrentResponder(stranger)).isFalse()
        assertThat(request.currentRound).isEqualTo(request.firstRound)
        assertThat(request.currentRound.proposedTimes).containsExactly(FIRST_PROPOSED_AT, SECOND_PROPOSED_AT)
        assertThat(request.currentRound.offers(SECOND_PROPOSED_AT)).isTrue()
        assertThat(request.currentRound.offers(SECOND_PROPOSED_AT.plusSeconds(1800))).isFalse()
    }

    @Test
    fun `대기 중이면 응답자는 수락과 거절을 신청자는 철회를 할 수 있다`() {
        val request = request()

        assertThat(request.availableActionsFor(receiver, NOW))
            .containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(request.availableActionsFor(requester, NOW)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(request.availableActionsFor(stranger, NOW)).isEmpty()
        // 역제안과 확정 취소는 아직 없는 기능이라 행동 목록에도 없다.
        assertThat(CoffeeChatRequestAction.entries.map { it.name }).containsExactly("ACCEPT", "REJECT", "WITHDRAW", "NUDGE")
    }

    @Test
    fun `후보가 하나라도 남아 있으면 수락할 수 있고 둘 다 지나면 수락만 빠진다`() {
        val request = request()

        // 첫 후보가 지난 순간: 두 번째 후보가 남았다.
        assertThat(request.availableActionsFor(receiver, FIRST_PROPOSED_AT)).contains(CoffeeChatRequestAction.ACCEPT)
        // 두 번째 후보 직전까지는 수락할 수 있다.
        assertThat(request.availableActionsFor(receiver, SECOND_PROPOSED_AT.minusNanos(1_000)))
            .contains(CoffeeChatRequestAction.ACCEPT)
        // 두 후보가 모두 지나도 응답 기한 전이면 신청은 대기이고 거절·철회는 할 수 있다.
        val late = request(responseDueAt = SECOND_PROPOSED_AT.plusSeconds(3600))
        assertThat(late.statusAt(SECOND_PROPOSED_AT)).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(late.availableActionsFor(receiver, SECOND_PROPOSED_AT)).containsExactly(CoffeeChatRequestAction.REJECT)
        assertThat(late.availableActionsFor(requester, SECOND_PROPOSED_AT)).containsExactly(CoffeeChatRequestAction.WITHDRAW)
    }

    @Test
    fun `응답 기한이 된 순간부터 만료이고 할 수 있는 행동이 없다`() {
        val dueAt = NOW.plusSeconds(600)
        val request = request(responseDueAt = dueAt)

        assertThat(request.statusAt(dueAt.minusNanos(1_000))).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(request.availableActionsFor(receiver, dueAt.minusNanos(1_000))).isNotEmpty()
        assertThat(request.statusAt(dueAt)).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(request.availableActionsFor(receiver, dueAt)).isEmpty()
        assertThat(request.availableActionsFor(requester, dueAt)).isEmpty()
    }

    @Test
    fun `끝난 신청에는 할 수 있는 행동이 없고 표시 상태는 저장된 상태 그대로다`() {
        listOf(
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = request(status = status)

            assertThat(request.availableActionsFor(receiver, NOW)).describedAs(status.name).isEmpty()
            assertThat(request.availableActionsFor(requester, NOW)).describedAs(status.name).isEmpty()
            // 응답 기한이 지난 뒤에도 대기가 아닌 상태는 만료로 바꿔 보여 주지 않는다.
            assertThat(request.statusAt(request.responseDueAt.plusSeconds(1))).isEqualTo(status)
        }
    }

    @Test
    fun `오픈채팅 링크는 확정된 신청의 당사자에게만 준다`() {
        val confirmed = request(status = CoffeeChatRequestStatus.CONFIRMED)
        assertThat(confirmed.openChatUrlFor(requester)?.value).isEqualTo(OPEN_CHAT_URL)
        assertThat(confirmed.openChatUrlFor(receiver)?.value).isEqualTo(OPEN_CHAT_URL)
        assertThat(confirmed.openChatUrlFor(stranger)).isNull()

        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = request(status = status)
            assertThat(request.openChatUrlFor(requester)).describedAs(status.name).isNull()
            assertThat(request.openChatUrlFor(receiver)).describedAs(status.name).isNull()
        }
    }

    @Test
    fun `확정하면 상태와 확정 일시와 상태 변경 시각이 바뀌고 나머지는 그대로다`() {
        val request = request()
        val at = NOW.plusSeconds(30).plusNanos(123_456_789)

        val confirmed = request.confirmed(SECOND_PROPOSED_AT, at)

        assertThat(confirmed.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(confirmed.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        // DB 정밀도(마이크로초)에 맞춘다.
        assertThat(confirmed.statusChangedAt).isEqualTo(NOW.plusSeconds(30).plusNanos(123_456_000))
        assertThat(confirmed.id).isEqualTo(request.id)
        assertThat(confirmed.responseDueAt).isEqualTo(request.responseDueAt)
        assertThat(confirmed.currentRoundNo).isEqualTo(request.currentRoundNo)
        assertThat(confirmed.story).isEqualTo(request.story)
        assertThat(request.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `지금 회차의 후보가 아닌 일시로는 확정할 수 없다`() {
        val thrown = catchThrowable { request().confirmed(SECOND_PROPOSED_AT.plusSeconds(1800), NOW) }

        assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `거절과 철회는 상태와 상태 변경 시각만 바꾼다`() {
        val request = request()

        val rejected = request.rejected(NOW)
        val withdrawn = request.withdrawn(NOW)

        assertThat(rejected.status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(rejected.statusChangedAt).isEqualTo(NOW)
        assertThat(rejected.confirmedStartAt).isNull()
        assertThat(withdrawn.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(withdrawn.statusChangedAt).isEqualTo(NOW)
        assertThat(withdrawn.confirmedStartAt).isNull()
    }

    @Test
    fun `응답을 기다리지 않는 신청은 확정 거절 철회로 바꿀 수 없다`() {
        val closed =
            listOf(
                request(status = CoffeeChatRequestStatus.CONFIRMED),
                request(status = CoffeeChatRequestStatus.REJECTED),
                request(status = CoffeeChatRequestStatus.EXPIRED),
                request(status = CoffeeChatRequestStatus.WITHDRAWN),
                // 저장된 상태는 대기지만 응답 기한이 지났다.
                request(responseDueAt = NOW),
            )

        closed.forEach { request ->
            listOf<(CoffeeChatRequest) -> Unit>(
                { it.confirmed(FIRST_PROPOSED_AT, NOW) },
                { it.rejected(NOW) },
                { it.withdrawn(NOW) },
            ).forEach { transition ->
                assertThat(catchThrowable { transition(request) })
                    .describedAs(request.toString())
                    .isInstanceOf(IllegalStateException::class.java)
            }
        }
    }

    private fun request(
        status: CoffeeChatRequestStatus = CoffeeChatRequestStatus.PENDING,
        responseDueAt: Instant = NOW.plusSeconds(600_000),
    ): CoffeeChatRequest =
        fixture.existingRequest(
            requesterId = requester.value,
            receiverId = receiver.value,
            status = status,
            responseDueAt = responseDueAt,
        )
}
