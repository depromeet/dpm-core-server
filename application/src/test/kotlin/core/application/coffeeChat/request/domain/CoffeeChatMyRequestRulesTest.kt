package core.application.coffeeChat.request.domain

import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule
import core.domain.coffeeChat.request.service.CoffeeChatUnmatchedRequestRule
import core.domain.coffeeChat.request.vo.CoffeeChatHistoryMonth
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.YearMonth

/** 내 커피챗 목록을 가르는 도메인 규칙: 예정·지난 약속의 경계, 성사되지 않은 신청과 끝난 시각, 히스토리의 달. */
class CoffeeChatMyRequestRulesTest {
    private val fixture = CoffeeChatRequestTestFixture()

    @Test
    fun `약속 시작 시각이 현재보다 뒤일 때만 예정된 약속이다`() {
        val startAt = Instant.parse("2027-01-04T10:00:00Z")

        assertThat(CoffeeChatAppointmentPhaseRule.isUpcoming(startAt, startAt.minusNanos(1_000))).isTrue()
        assertThat(CoffeeChatAppointmentPhaseRule.isUpcoming(startAt, startAt)).isFalse()
        assertThat(CoffeeChatAppointmentPhaseRule.isUpcoming(startAt, startAt.plusNanos(1_000))).isFalse()
    }

    @Test
    fun `지난 약속의 기준 시각은 현재다`() {
        // 소요 시간이 정해지면 이 값이 now - 소요 시간으로 바뀐다. 그때 이 테스트와 저장소 통합 테스트의 경계가 함께 바뀐다.
        assertThat(CoffeeChatAppointmentPhaseRule.pastUntil(NOW)).isEqualTo(NOW)
    }

    @Test
    fun `거절과 철회는 그 상태가 된 시각에 끝난 것으로 본다`() {
        val changedAt = NOW.minusSeconds(30)
        listOf(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestStatus.WITHDRAWN).forEach { status ->
            val request =
                fixture.existingRequest(
                    requesterId = 1,
                    receiverId = 2,
                    status = status,
                    requestedAt = NOW.minusSeconds(600),
                    statusChangedAt = changedAt,
                )

            assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, NOW)).isEqualTo(changedAt)
            assertThat(CoffeeChatUnmatchedRequestRule.isUnmatched(request, NOW)).isTrue()
        }
    }

    @Test
    fun `만료는 배치가 상태를 바꾼 시각이 아니라 응답 기한에 끝난 것으로 본다`() {
        val dueAt = NOW.minusSeconds(3_600)
        val request =
            fixture.existingRequest(
                requesterId = 1,
                receiverId = 2,
                status = CoffeeChatRequestStatus.EXPIRED,
                requestedAt = NOW.minusSeconds(7_200),
                statusChangedAt = NOW.minusSeconds(60),
                responseDueAt = dueAt,
            )

        assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, NOW)).isEqualTo(dueAt)
    }

    @Test
    fun `대기 신청은 응답 기한이 된 순간부터 성사되지 않은 신청이다`() {
        val dueAt = NOW.plusSeconds(60)
        val request =
            fixture.existingRequest(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(600), responseDueAt = dueAt)

        assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, dueAt.minusNanos(1_000))).isNull()
        assertThat(CoffeeChatUnmatchedRequestRule.isUnmatched(request, dueAt.minusNanos(1_000))).isFalse()
        assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, dueAt)).isEqualTo(dueAt)
        assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, dueAt.plusSeconds(86_400))).isEqualTo(dueAt)
    }

    @Test
    fun `확정된 약속은 시작 시각이 지나도 성사되지 않은 신청이 아니다`() {
        val request =
            fixture.existingRequest(
                requesterId = 1,
                receiverId = 2,
                status = CoffeeChatRequestStatus.CONFIRMED,
                requestedAt = NOW.minusSeconds(86_400 * 20),
                confirmedStartAt = NOW.minusSeconds(86_400),
            )

        assertThat(CoffeeChatUnmatchedRequestRule.closedAt(request, NOW)).isNull()
        assertThat(CoffeeChatUnmatchedRequestRule.isUnmatched(request, NOW)).isFalse()
    }

    @Test
    fun `끝난 시각의 기준이 되는 저장 상태는 서로 겹치지 않고 대기와 확정을 담지 않는다`() {
        val statusChange = CoffeeChatUnmatchedRequestRule.CLOSED_AT_STATUS_CHANGE
        val responseDue = CoffeeChatUnmatchedRequestRule.CLOSED_AT_RESPONSE_DUE

        assertThat(statusChange).containsExactlyInAnyOrder(CoffeeChatRequestStatus.REJECTED, CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(responseDue).containsExactly(CoffeeChatRequestStatus.EXPIRED)
        // 상태가 늘면 이 단언이 깨진다. 새 상태를 히스토리의 어느 목록에 둘지 정한 뒤 규칙과 저장소 조건을 함께 고친다.
        assertThat(CoffeeChatRequestStatus.entries - statusChange - responseDue)
            .containsExactlyInAnyOrder(CoffeeChatRequestStatus.PENDING, CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `히스토리의 달은 한국 시간 1일 0시에 시작하고 다음 달 1일 0시 직전에 끝난다`() {
        val december = requireNotNull(CoffeeChatHistoryMonth.parseOrNull("2026-12"))

        assertThat(december.yearMonth).isEqualTo(YearMonth.of(2026, 12))
        assertThat(december.startInclusive).isEqualTo(Instant.parse("2026-11-30T15:00:00Z"))
        assertThat(december.endExclusive).isEqualTo(Instant.parse("2026-12-31T15:00:00Z"))
        assertThat(requireNotNull(CoffeeChatHistoryMonth.parseOrNull("2027-01")).startInclusive).isEqualTo(december.endExclusive)
    }

    @Test
    fun `달은 YYYY-MM 형식만 읽는다`() {
        listOf("2026-1", "2026-13", "2026-00", "26-12", "2026/12", "2026-12-01", " 2026-12", "2026-12 ", "abcd-ef", "", "٢٠٢٦-١٢")
            .forEach { assertThat(CoffeeChatHistoryMonth.parseOrNull(it)).describedAs(it).isNull() }
    }

    @Test
    fun `달은 1970년 1월부터 9998년 12월까지만 받는다`() {
        assertThat(CoffeeChatHistoryMonth.parseOrNull("1969-12")).isNull()
        assertThat(CoffeeChatHistoryMonth.parseOrNull("1970-01")).isNotNull()
        assertThat(CoffeeChatHistoryMonth.parseOrNull("9998-12")).isNotNull()
        assertThat(CoffeeChatHistoryMonth.parseOrNull("9999-01")).isNull()
        assertThat(CoffeeChatHistoryMonth.parseOrNull("0000-01")).isNull()
        assertThatThrownBy { CoffeeChatHistoryMonth(YearMonth.of(9999, 1)) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
