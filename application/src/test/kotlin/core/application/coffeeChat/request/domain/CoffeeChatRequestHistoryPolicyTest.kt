package core.application.coffeeChat.request.domain

import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CoffeeChatRequestHistoryPolicyTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val target = MemberId(2)

    @Test
    fun `보낸 신청이 없으면 신청할 수 있다`() {
        assertThat(judge()).isEqualTo(CoffeeChatRequestEligibility.requestable())
    }

    @Test
    fun `대기 2건까지는 보낼 수 있고 3건이면 막힌다`() {
        assertThat(judge(pending(3), pending(4)).isRequestable).isTrue()
        assertThat(judge(pending(3), pending(4), pending(5)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED)
        assertThat(CoffeeChatRequestHistoryPolicy.MAX_SENT_PENDING).isEqualTo(3)
    }

    @Test
    fun `이 상대에 대한 사유가 대기 한도보다 먼저다`() {
        assertThat(judge(pending(2), pending(3), pending(4)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        val rejected = closed(CoffeeChatRequestStatus.REJECTED, changedAt = now.minusSeconds(1))
        val result = judge(rejected, pending(3), pending(4), pending(5))
        assertThat(result.blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(result.reapplyAvailableAt).isEqualTo(now.minusSeconds(1).plus(Duration.ofDays(7)))
    }

    @Test
    fun `거절은 거절 시각부터 만료는 응답 기한부터 7일을 센다`() {
        val sevenDays = Duration.ofDays(7)
        val rejectedAt = now.minus(sevenDays).plusSeconds(1)
        assertThat(judge(closed(CoffeeChatRequestStatus.REJECTED, changedAt = rejectedAt)).reapplyAvailableAt)
            .isEqualTo(rejectedAt.plus(sevenDays))
        // 정확히 7일이 지난 시각에는 풀린다.
        assertThat(judge(closed(CoffeeChatRequestStatus.REJECTED, changedAt = now.minus(sevenDays))).isRequestable).isTrue()

        val dueAt = now.minus(sevenDays).plusSeconds(1)
        val expired = closed(CoffeeChatRequestStatus.EXPIRED, changedAt = now, dueAt = dueAt)
        assertThat(judge(expired).reapplyAvailableAt).isEqualTo(dueAt.plus(sevenDays))
        assertThat(
            judge(closed(CoffeeChatRequestStatus.EXPIRED, changedAt = now, dueAt = now.minus(sevenDays))).isRequestable,
        ).isTrue()
    }

    @Test
    fun `거절과 만료가 여러 번이면 가장 늦게 풀리는 시각을 따른다`() {
        val older = closed(CoffeeChatRequestStatus.REJECTED, changedAt = now.minus(Duration.ofDays(6)))
        val newer = closed(CoffeeChatRequestStatus.EXPIRED, changedAt = now, dueAt = now.minus(Duration.ofDays(1)))

        assertThat(judge(older, newer).reapplyAvailableAt).isEqualTo(now.plus(Duration.ofDays(6)))
        assertThat(judge(newer, older).reapplyAvailableAt).isEqualTo(now.plus(Duration.ofDays(6)))
    }

    @Test
    fun `응답 기한이 된 대기 신청은 만료로 센다`() {
        val overdue = pending(2, dueAt = now)
        val result = judge(overdue, pending(3, dueAt = now), pending(4, dueAt = now.minusSeconds(1)))

        // 대기 3건이 모두 기한이 지나 한도에 걸리지 않고, 이 상대에게는 재신청 제한이 걸린다.
        assertThat(result.blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(result.reapplyAvailableAt).isEqualTo(now.plus(Duration.ofDays(7)))
        // 기한이 1마이크로초라도 남았으면 아직 대기다.
        assertThat(judge(pending(2, dueAt = now.plusNanos(1_000))).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
    }

    @Test
    fun `확정된 신청과 다른 상대의 거절은 판정에 영향을 주지 않는다`() {
        val confirmed = CoffeeChatSentRequest(target, CoffeeChatRequestStatus.CONFIRMED, now, now.plusSeconds(60))
        val rejectedByOther =
            CoffeeChatSentRequest(MemberId(3), CoffeeChatRequestStatus.REJECTED, now, now.plusSeconds(60))

        assertThat(judge(confirmed, rejectedByOther).isRequestable).isTrue()
    }

    private fun judge(vararg sent: CoffeeChatSentRequest): CoffeeChatRequestEligibility = CoffeeChatRequestHistoryPolicy.judge(sent.toList(), target, now)

    private fun pending(
        receiverId: Long,
        dueAt: Instant = now.plus(Duration.ofDays(3)),
    ) = CoffeeChatSentRequest(MemberId(receiverId), CoffeeChatRequestStatus.PENDING, dueAt.minus(Duration.ofDays(7)), dueAt)

    private fun closed(
        status: CoffeeChatRequestStatus,
        changedAt: Instant,
        dueAt: Instant = changedAt.plus(Duration.ofDays(1)),
    ) = CoffeeChatSentRequest(target, status, changedAt, dueAt)
}
