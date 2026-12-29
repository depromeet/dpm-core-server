package core.application.coffeeChat.request.application.scheduler

import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.scheduling.annotation.Scheduled
import java.time.Duration
import java.time.Instant

/** 주기 실행 한 번이 네 작업을 정해진 순서로 모두 돌리고, 한 작업의 실패가 나머지를 막지 않는지 본다. */
class CoffeeChatRequestSchedulerTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val scheduler = CoffeeChatRequestScheduler(fixture.scheduleService)

    @Test
    fun `한 번 실행하면 만료 전환과 무응답 안내와 응답 리마인드와 만남 리마인드를 차례로 처리한다`() {
        seed()

        scheduler.run()

        assertThat(fixture.events.filter { it.startsWith("expire:") || it.startsWith("remind:") }).containsExactly(
            "expire:1",
            "remind:NO_RESPONSE_NOTICE:2",
            "remind:RESPONSE_REMINDER:2",
            "remind:MEETING_EVE:3",
        )
        assertThat(fixture.inbox.all().map { "${it.recipientId.value} ${it.type}" }).containsExactlyInAnyOrder(
            "1 REQUEST_EXPIRED",
            "1 REQUEST_NO_RESPONSE",
            "3 REQUEST_RESPONSE_REMINDER",
            "4 MEETING_EVE_REMINDER",
            "5 MEETING_EVE_REMINDER",
        )
        // 만료된 신청에는 같은 실행에서 안내나 리마인드가 가지 않는다.
        assertThat(fixture.inbox.all().filter { it.target.id == 1L }.map { it.type }).containsExactly("REQUEST_EXPIRED")

        // 다음 주기에는 할 일이 없다.
        fixture.events.clear()
        scheduler.run()
        assertThat(fixture.events).noneMatch { it.startsWith("expire:") || it.startsWith("remind:") }
        assertThat(fixture.inbox.all()).hasSize(5)
    }

    @Test
    fun `한 작업이 통째로 실패해도 나머지 작업은 실행하고 실패한 작업은 다음 주기에 다시 한다`() {
        seed()
        fixture.reminders.beforeFindExpiryCandidates = { error("DB 장애를 흉내 냅니다") }

        scheduler.run()

        assertThat(fixture.requests.all().single { it.requireId().value == 1L }.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(fixture.inbox.all().map { it.type }).containsExactlyInAnyOrder(
            "REQUEST_NO_RESPONSE",
            "REQUEST_RESPONSE_REMINDER",
            "MEETING_EVE_REMINDER",
            "MEETING_EVE_REMINDER",
        )

        fixture.reminders.beforeFindExpiryCandidates = {}
        scheduler.run()
        assertThat(fixture.requests.all().single { it.requireId().value == 1L }.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(fixture.inbox.all()).hasSize(5)
    }

    @Test
    fun `주기는 기본 5분이고 앞 실행이 끝난 뒤부터 세며 설정으로 바꿀 수 있다`() {
        val scheduled = CoffeeChatRequestScheduler::class.java.getDeclaredMethod("run").getAnnotation(Scheduled::class.java)

        assertThat(scheduled.fixedDelayString).isEqualTo("\${coffee-chat.request-schedule.interval-ms:300000}")
        assertThat(scheduled.initialDelayString).isEqualTo(scheduled.fixedDelayString)
        assertThat(scheduled.cron).isEmpty()
        assertThat(scheduled.fixedRateString).isEmpty()
    }

    /** 전날 20시 KST(2027-01-03) 시점에 기한이 지난 신청(1), 50시간째 응답이 없는 신청(2), 내일 약속이 확정된 신청(3)을 둔다. */
    private fun seed() {
        (1L..5L).forEach { fixture.deeper(it) }
        fixture.clock.now = EVE_AT
        fixture.existingRequest(1, 2, requestedAt = EVE_AT.minus(CoffeeChatRequest.RESPONSE_PERIOD))
        fixture.existingRequest(1, 3, requestedAt = EVE_AT.minus(Duration.ofHours(50)))
        fixture.existingRequest(4, 5, status = CoffeeChatRequestStatus.CONFIRMED, requestedAt = NOW, statusChangedAt = NOW)
    }

    private companion object {
        val EVE_AT: Instant = Instant.parse("2027-01-03T11:00:00Z")
    }
}
