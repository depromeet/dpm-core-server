package core.it.coffeeChat.request

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestCursorCodec
import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatPastAppointmentsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUnmatchedRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUpcomingAppointmentsResponse
import core.application.common.exception.BusinessException
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatMyRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatUnmatchedRequestRule
import core.domain.coffeeChat.request.vo.CoffeeChatHistoryMonth
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.FIRST_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SECOND_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SEED_OPEN_CHAT_URL
import core.persistence.coffeeChat.request.repository.CoffeeChatMyRequestRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestReminderRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Duration
import java.time.Instant

/**
 * 내 커피챗 목록(예정된 약속·신청함·히스토리) 조회를 실제 MySQL 에서 검증한다.
 * 신청·회차·처리 기록 테이블은 배포 SQL 세 개(테이블 생성, 응답용 컬럼 추가, 처리 기록 추가)를 순서대로 적용한 구조다.
 * 이 기능은 스키마를 바꾸지 않는다.
 *
 * Fake 로는 볼 수 없는 것
 * - 실제 SQL 의 당사자 조건·상태 조건·방향 필터와, 건수가 목록과 같은 조건으로 세어지는지
 * - 응답 기한과 약속 시작 시각의 경계가 마이크로초 단위로 도메인 판정과 같은지(신청함 ↔ 성사되지 않은 신청, 예정 ↔ 지난 약속)
 * - 한국 시간의 달 경계, 정렬과 같은 시각이 걸린 페이지 경계, SQL 의 정렬 값이 도메인의 끝난 시각과 같은지
 * - 마이크로초까지 담긴 정렬 값이 커서 → 다음 요청 → DATETIME(6) 비교를 거쳐도 어긋나지 않는지(내림차순 세 목록과 오름차순 예정 목록)
 * - 상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 회원 행에서 이름·파트를 읽어 항목이 남는지
 * - 페이지의 항목 수와 무관하게 실행하는 SQL 수가 같은지, 기존 인덱스(회원이 앞에 오는 인덱스)로 읽는지
 * - 신청함의 가능한 행동(콕 찌르기 포함)이 48시간 경계와 실제 처리 기록 행(찌른 기록, 다른 회차·다른 종류의 기록),
 *   응답·철회·만료 뒤에 신청 상세, 그리고 그 신청을 가리키는 알림함 알림과 같은지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatMyRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatMyRequestMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatMyRequestQueryService

    @Autowired lateinit var port: CoffeeChatMyRequestPersistencePort

    @Autowired lateinit var requestPort: CoffeeChatRequestPersistencePort

    @Autowired lateinit var createService: CoffeeChatRequestCommandService

    @Autowired lateinit var responseService: CoffeeChatRequestResponseService

    @Autowired lateinit var detailService: CoffeeChatRequestQueryService

    @Autowired lateinit var nudgeService: CoffeeChatRequestNudgeService

    @Autowired lateinit var scheduleService: CoffeeChatRequestScheduleService

    @Autowired lateinit var inboxQueries: InboxNotificationQueryService

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var dsl: DSLContext

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture

    private val me = MemberId(1)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatRequestMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        fixture.deeper(1)
        fixture.deeper(2, part = "DESIGN")
        fixture.deeper(3, part = "WEB")
        (4L..6L).forEach { fixture.deeper(it) }
    }

    // ---------- 예정된 약속 ----------

    @Test
    fun `예정된 약속은 내가 당사자인 확정 약속 중 아직 시작하지 않은 것만 시작 시각이 이른 순으로 준다`() {
        val later = confirmed(1, 2, NOW.plus(Duration.ofDays(3)))
        val sooner = confirmed(3, 1, NOW.plus(Duration.ofDays(1)))
        confirmed(1, 4, NOW.minus(Duration.ofDays(1)))
        pending(1, 5, NOW.minusSeconds(60))
        closed("REJECTED", 5, 1, NOW.minusSeconds(60))
        closed("WITHDRAWN", 1, 6, NOW.minusSeconds(60))
        // 다른 회원끼리의 약속
        confirmed(2, 3, NOW.plus(Duration.ofDays(2)))

        val response = upcoming()

        assertThat(response.totalCount).isEqualTo(2)
        assertThat(response.appointments.map { it.requestId }).containsExactly(sooner, later)
        val received = response.appointments[0]
        assertThat(received.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(received.confirmedStartAt).isEqualTo(NOW.plus(Duration.ofDays(1)))
        assertThat(received.counterpart.memberId).isEqualTo(3L)
        assertThat(received.counterpart.name).isEqualTo("디퍼3")
        assertThat(received.counterpart.part).isEqualTo(MemberPart.WEB)
        assertThat(received.place.name).isEqualTo("카페")
        assertThat(received.place.address).isEqualTo("서울")
        assertThat(received.place.naverMapUrl).isEqualTo("https://naver.me/seed")
        assertThat(received.openChatUrl).isEqualTo(SEED_OPEN_CHAT_URL)
        val sent = response.appointments[1]
        assertThat(sent.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(sent.counterpart.memberId).isEqualTo(2L)
        assertThat(sent.counterpart.part).isEqualTo(MemberPart.DESIGN)
        // 상대도 같은 약속을 받은 방향으로 본다.
        assertThat(upcoming(MemberId(2)).appointments.map { it.requestId to it.direction })
            .containsExactly(
                confirmedIdOf(2, 3) to CoffeeChatRequestDirection.SENT,
                later to CoffeeChatRequestDirection.RECEIVED,
            )
    }

    @Test
    fun `약속 시작 시각이 된 순간 예정된 약속에서 만남 기록으로 넘어간다`() {
        val startAt = Instant.parse("2026-12-29T05:00:00.000123Z")
        val sent = confirmed(1, 2, startAt)
        val received = confirmed(3, 1, startAt.plus(Duration.ofHours(1)))

        // 시작 1마이크로초 전, 그리고 그보다 뒤지만 아직 시작 전인 마이크로초 아래의 시각
        listOf(startAt.minusNanos(1_000), startAt.minusNanos(1)).forEach { before ->
            clock.now = before
            assertThat(upcoming().appointments.map { it.requestId }).containsExactly(sent, received)
            assertThat(pastPages().single().metCount).isZero()
            assertThat(pastPages().single().appointments).isEmpty()
        }

        listOf(startAt, startAt.plusNanos(1), startAt.plusNanos(1_000)).forEach { after ->
            clock.now = after
            val upcoming = upcoming()
            assertThat(upcoming.totalCount).isEqualTo(1)
            assertThat(upcoming.appointments.map { it.requestId }).containsExactly(received)
            assertThat(pastPages().single().metCount).isEqualTo(1)
            assertThat(pastPages().single().totalCount).isEqualTo(1)
            assertThat(pastPages().single().appointments.map { it.requestId }).containsExactly(sent)
        }
    }

    @Test
    fun `예정된 약속은 시작 시각이 같은 약속이 페이지 경계에 걸려도 이른 순으로 빠지거나 겹치지 않는다`() {
        val sameStart = NOW.plus(Duration.ofDays(2))
        val rows =
            listOf(
                // 지금보다 1 마이크로초 뒤에 시작하는 약속부터 예정이다.
                confirmed(1, 2, NOW.plusNanos(1_000)) to NOW.plusNanos(1_000),
                confirmed(1, 3, sameStart) to sameStart,
                confirmed(4, 1, sameStart) to sameStart,
                confirmed(5, 1, sameStart) to sameStart,
                confirmed(1, 6, NOW.plus(Duration.ofDays(9))) to NOW.plus(Duration.ofDays(9)),
            )
        // 지금 시작하는 약속과 지난 약속, 다른 회원끼리의 약속은 예정 목록과 건수에 없다.
        confirmed(1, 2, NOW)
        confirmed(3, 1, NOW.minus(Duration.ofDays(1)))
        confirmed(2, 3, sameStart)
        val expected = rows.sortedWith(compareBy<Pair<Long, Instant>> { it.second }.thenBy { it.first }).map { it.first }

        (1..6).forEach { size ->
            val pages = upcomingPages(size = size)

            assertThat(pages.flatMap { page -> page.appointments.map { it.requestId } }).describedAs("size=$size").containsExactlyElementsOf(expected)
            assertThat(pages.dropLast(1)).allSatisfy { assertThat(it.appointments).hasSize(size) }
            // 건수는 커서와 무관하게 같은 판정 시각의 전체 예정 건수다.
            assertThat(pages.map { it.totalCount }).describedAs("size=$size").containsOnly(5L)
        }
        assertThat(port.countUpcomingAppointments(me, NOW)).isEqualTo(5)
    }

    // ---------- 마이크로초 커서 ----------

    @Test
    fun `마이크로초까지 같은 신청과 1 마이크로초 차이인 신청이 섞여도 내림차순 세 목록을 한 건씩 끝까지 읽는다`() {
        clock.now = MICRO_BASE.plus(Duration.ofDays(1))
        val pendingRows = MICRO_OFFSETS.mapIndexed { index, micros -> pending(1, 2L + index % 5, MICRO_BASE.plusNanos(micros * 1_000)) to micros }
        val pastRows = MICRO_OFFSETS.mapIndexed { index, micros -> confirmed(2L + index % 5, 1, MICRO_BASE.plusNanos(micros * 1_000)) to micros }
        val unmatchedRows =
            MICRO_OFFSETS.mapIndexed { index, micros ->
                val closedAt = MICRO_BASE.plusNanos(micros * 1_000)
                // 거절·철회는 상태가 바뀐 시각, 만료는 응답 기한이 끝난 시각이다. 세 가지가 같은 마이크로초에 섞인다.
                when (index % 3) {
                    0 -> closed("REJECTED", 1, 2L + index % 5, closedAt)
                    1 -> closed("WITHDRAWN", 2L + index % 5, 1, closedAt)
                    else -> closed("EXPIRED", 1, 2L + index % 5, clock.now, responseDueAt = closedAt)
                } to micros
            }

        val pending = pendingPages(size = 1)
        val past = pastPages(size = 1)
        val unmatched = unmatchedPages(size = 1)

        assertMicrosecondWalk(pendingRows, newestFirst = true, pending.map { it.requests.map { item -> item.requestId to item.requestedAt } }, pending.map { it.nextCursor })
        assertMicrosecondWalk(pastRows, newestFirst = true, past.map { it.appointments.map { item -> item.requestId to item.confirmedStartAt } }, past.map { it.nextCursor })
        assertMicrosecondWalk(unmatchedRows, newestFirst = true, unmatched.map { it.requests.map { item -> item.requestId to item.closedAt } }, unmatched.map { it.nextCursor })
        assertThat(pending.map { it.counts.all }).containsOnly(MICRO_OFFSETS.size.toLong())
        assertThat(past.map { it.totalCount }).containsOnly(MICRO_OFFSETS.size.toLong())
        assertThat(unmatched.map { it.totalCount }).containsOnly(MICRO_OFFSETS.size.toLong())
    }

    @Test
    fun `마이크로초까지 같은 약속과 1 마이크로초 차이인 약속이 섞여도 오름차순 예정 목록을 한 건씩 끝까지 읽는다`() {
        clock.now = MICRO_BASE.minus(Duration.ofDays(1))
        val rows = MICRO_OFFSETS.mapIndexed { index, micros -> confirmed(1, 2L + index % 5, MICRO_BASE.plusNanos(micros * 1_000)) to micros }

        val pages = upcomingPages(size = 1)

        assertMicrosecondWalk(rows, newestFirst = false, pages.map { it.appointments.map { item -> item.requestId to item.confirmedStartAt } }, pages.map { it.nextCursor })
        assertThat(pages.map { it.totalCount }).containsOnly(MICRO_OFFSETS.size.toLong())
    }

    // ---------- 신청함 ----------

    @Test
    fun `신청함의 건수와 목록은 같은 조건으로 세고 방향으로 걸러진다`() {
        val sent = listOf(pending(1, 2, NOW.minusSeconds(500)), pending(1, 3, NOW.minusSeconds(400)), pending(1, 4, NOW.minusSeconds(300)))
        val received = listOf(pending(5, 1, NOW.minusSeconds(200)), pending(6, 1, NOW.minusSeconds(100)))
        // 신청함에 들어가지 않는 내 신청: 기한이 지금인 대기, 만료·거절·철회로 저장된 신청, 확정 약속
        pending(1, 5, NOW.minus(Duration.ofDays(7)), responseDueAt = NOW)
        pending(4, 1, NOW.minus(Duration.ofDays(8)), responseDueAt = NOW.minus(Duration.ofDays(1)))
        closed("EXPIRED", 1, 6, NOW.minus(Duration.ofDays(1)))
        closed("REJECTED", 2, 1, NOW.minusSeconds(60))
        closed("WITHDRAWN", 1, 2, NOW.minusSeconds(60))
        confirmed(1, 3, NOW.plus(Duration.ofDays(1)))
        confirmed(3, 1, NOW.minus(Duration.ofDays(1)))
        // 다른 회원끼리의 대기 신청
        pending(2, 3, NOW.minusSeconds(50))
        pending(4, 5, NOW.minusSeconds(40))

        CoffeeChatMyRequestDirectionFilter.entries.forEach { filter ->
            pendingPages(filter = filter, size = 2).forEach { page ->
                assertThat(page.counts.all).describedAs(filter.name).isEqualTo(5)
                assertThat(page.counts.received).describedAs(filter.name).isEqualTo(2)
                assertThat(page.counts.sent).describedAs(filter.name).isEqualTo(3)
            }
        }
        val all = pendingPages(size = 2).flatMap { it.requests }
        val onlyReceived = pendingPages(filter = CoffeeChatMyRequestDirectionFilter.RECEIVED, size = 1).flatMap { it.requests }
        val onlySent = pendingPages(filter = CoffeeChatMyRequestDirectionFilter.SENT, size = 2).flatMap { it.requests }
        assertThat(all.map { it.requestId }).containsExactlyElementsOf((sent + received).reversed())
        assertThat(onlyReceived.map { it.requestId }).containsExactlyElementsOf(received.reversed())
        assertThat(onlyReceived.map { it.direction }).containsOnly(CoffeeChatRequestDirection.RECEIVED)
        assertThat(onlyReceived.map { it.currentResponder }).containsOnly(true)
        assertThat(onlyReceived.map { it.availableActions }.distinct())
            .containsExactly(listOf(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT))
        assertThat(onlySent.map { it.requestId }).containsExactlyElementsOf(sent.reversed())
        assertThat(onlySent.map { it.direction }).containsOnly(CoffeeChatRequestDirection.SENT)
        assertThat(onlySent.map { it.currentResponder }).containsOnly(false)
        assertThat(onlySent.map { it.availableActions }.distinct()).containsExactly(listOf(CoffeeChatRequestAction.WITHDRAW))
        val newest = all.first()
        assertThat(newest.counterpart.memberId).isEqualTo(6L)
        assertThat(newest.counterpart.name).isEqualTo("디퍼6")
        assertThat(newest.requestedAt).isEqualTo(NOW.minusSeconds(100))
        assertThat(newest.currentRound.roundNo).isEqualTo(1)
        assertThat(newest.currentRound.firstProposedAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(newest.currentRound.secondProposedAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(newest.currentRound.responseDueAt).isEqualTo(NOW.minusSeconds(100).plus(Duration.ofDays(7)))
        assertThat(newest.viewedByReceiver).isFalse()
    }

    @Test
    fun `응답 기한이 된 순간 신청함에서 성사되지 않은 신청으로 넘어간다`() {
        val dueAt = Instant.parse("2026-12-29T04:00:00.000456Z")
        val sent = pending(1, 2, dueAt.minus(Duration.ofDays(7)), responseDueAt = dueAt)
        val received = pending(3, 1, dueAt.minus(Duration.ofDays(7)).plusSeconds(1), responseDueAt = dueAt)

        // 기한 1마이크로초 전, 그리고 그보다 뒤지만 아직 기한 전인 마이크로초 아래의 시각
        listOf(dueAt.minusNanos(1_000), dueAt.minusNanos(1)).forEach { before ->
            clock.now = before
            val page = pendingPages().single()
            assertThat(page.requests.map { it.requestId }).containsExactly(received, sent)
            assertThat(listOf(page.counts.all, page.counts.received, page.counts.sent)).containsExactly(2L, 1L, 1L)
            assertThat(unmatchedPages().single().totalCount).isZero()
            assertThat(unmatchedPages().single().requests).isEmpty()
        }

        listOf(dueAt, dueAt.plusNanos(1), dueAt.plusNanos(1_000)).forEach { after ->
            clock.now = after
            val page = pendingPages().single()
            assertThat(page.requests).isEmpty()
            assertThat(listOf(page.counts.all, page.counts.received, page.counts.sent)).containsOnly(0L)
            CoffeeChatMyRequestDirectionFilter.entries.forEach { assertThat(pendingPages(filter = it).single().requests).isEmpty() }
            val unmatched = unmatchedPages().single()
            assertThat(unmatched.totalCount).isEqualTo(2)
            assertThat(unmatched.requests.map { it.requestId }).containsExactly(received, sent)
            assertThat(unmatched.requests.map { it.status }).containsOnly(CoffeeChatRequestStatus.EXPIRED)
            assertThat(unmatched.requests.map { it.closedAt }).containsOnly(dueAt)
            // 상세도 같은 순간부터 만료로 보여 준다.
            assertThat(detailService.getDetail(me, CoffeeChatRequestId(sent)).status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        }
        // 조회는 저장된 상태를 바꾸지 않는다.
        assertThat(fixture.requestCount("status = 'PENDING'")).isEqualTo(2)
    }

    // ---------- 신청함의 콕 찌르기: 신청 상세·알림함과 같은 판정 ----------

    @Test
    fun `신청함의 콕 찌르기는 신청 후 48시간이 된 순간부터 있고 받은 회원에게는 없으며 신청 상세와 알림함과 같다`() {
        val requestedAt = Instant.parse("2026-12-29T03:00:00.000456Z")
        val nudgeAt = requestedAt.plus(Duration.ofHours(48))
        clock.now = requestedAt
        val sent = createService.create(me, body(receiverMemberId = 2)).response.requestId
        val received = createService.create(MemberId(3), body(receiverMemberId = 1)).response.requestId

        // 신청 직후, 48시간 1마이크로초 전, 그리고 그보다 뒤지만 아직 48시간 전인 마이크로초 아래의 시각
        listOf(requestedAt, nudgeAt.minusNanos(1_000), nudgeAt.minusNanos(1)).forEach { before ->
            clock.now = before
            assertActions(me, sent, CoffeeChatRequestAction.WITHDRAW)
            assertActions(MemberId(2), sent, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
            assertActions(me, received, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
            assertActions(MemberId(3), received, CoffeeChatRequestAction.WITHDRAW)
        }

        // 정각, 직후, 며칠 뒤
        listOf(nudgeAt, nudgeAt.plusNanos(1), nudgeAt.plusNanos(1_000), requestedAt.plus(Duration.ofDays(5))).forEach { after ->
            clock.now = after
            assertActions(me, sent, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
            assertActions(MemberId(2), sent, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
            // 받은 신청에는 없다. 그 신청을 보낸 회원의 신청함에는 있다.
            assertActions(me, received, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
            assertActions(MemberId(3), received, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        }
        // 응답 기한 직전: 두 후보 일시가 지나 수락은 세 곳 모두에서 빠지고, 콕 찌르기는 남는다.
        clock.now = requestedAt.plus(Duration.ofDays(7)).minusNanos(1_000)
        assertActions(me, sent, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertActions(MemberId(2), sent, CoffeeChatRequestAction.REJECT)
        assertActions(me, received, CoffeeChatRequestAction.REJECT)
        assertActions(MemberId(3), received, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        // 조회는 처리 기록을 남기지 않는다.
        assertThat(fixture.reminderCount()).isZero()
    }

    @Test
    fun `한 페이지에 찌른 신청과 찌를 수 있는 신청과 아직 이른 신청과 받은 신청이 섞여 있어도 건마다 신청 상세와 알림함과 같다`() {
        val nudged = createService.create(me, body(receiverMemberId = 2)).response.requestId
        val withOtherRecords = createService.create(me, body(receiverMemberId = 3)).response.requestId
        val received = createService.create(MemberId(5), body(receiverMemberId = 1)).response.requestId
        clock.now = NOW.plus(Duration.ofHours(2))
        val young = createService.create(me, body(receiverMemberId = 4)).response.requestId
        // 다른 종류의 처리 기록과 다른 회차에서 찌른 기록은 지금 회차의 콕 찌르기를 막지 않는다.
        fixture.reminder(withOtherRecords, "NO_RESPONSE_NOTICE", NOW.plus(Duration.ofHours(24)))
        fixture.reminder(withOtherRecords, "NUDGE", NOW.plus(Duration.ofHours(30)), roundNo = 2)
        clock.now = NOW.plus(Duration.ofHours(49))
        listOf(nudged, withOtherRecords).forEach {
            assertActions(me, it, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        }

        val state = nudgeService.nudge(me, CoffeeChatRequestId(nudged))

        assertThat(state.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(fixture.reminderCount("coffee_chat_request_id = $nudged and round_no = 1 and kind = 'NUDGE'")).isEqualTo(1)
        // 신청함 한 페이지와 알림함 한 페이지를 각각 한 번씩만 읽어 견준다.
        val expected =
            mapOf(
                nudged to listOf(CoffeeChatRequestAction.WITHDRAW),
                withOtherRecords to listOf(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE),
                young to listOf(CoffeeChatRequestAction.WITHDRAW),
                received to listOf(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT),
            )
        val page = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20)
        assertThat(page.requests.associate { it.requestId to it.availableActions }).isEqualTo(expected)
        val inbox = inbox(me)
        assertThat(inbox.map { it.targetId }).containsExactlyInAnyOrderElementsOf(expected.keys)
        inbox.forEach { assertThat(it.availableActions).describedAs("request ${it.targetId}").isEqualTo(expected[it.targetId]?.map { a -> a.name }) }
        expected.forEach { (id, actions) -> assertActions(me, id, *actions.toTypedArray()) }
        // 받은 회원 쪽은 찔린 뒤에도 그대로다. 찔렸다는 알림과 신청 도착 알림이 같은 행동을 준다.
        assertThat(inbox(MemberId(2)).map { it.type }).containsExactlyInAnyOrder("REQUEST_RECEIVED", "REQUEST_NUDGED")
        assertActions(MemberId(2), nudged, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertActions(MemberId(5), received, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)

        // 시간이 더 지나면 이르던 신청에 생기고, 찌른 신청에는 같은 회차에서 다시 생기지 않는다.
        clock.now = NOW.plus(Duration.ofHours(50))
        assertActions(me, young, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertActions(me, nudged, CoffeeChatRequestAction.WITHDRAW)
        assertActions(me, withOtherRecords, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
    }

    @Test
    fun `수락과 거절과 철회 뒤에는 양쪽 신청함에 없고 신청 상세와 알림함에도 가능한 행동이 없다`() {
        val toAccept = createService.create(me, body(receiverMemberId = 2)).response.requestId
        val toReject = createService.create(me, body(receiverMemberId = 3)).response.requestId
        val toWithdraw = createService.create(me, body(receiverMemberId = 4)).response.requestId
        val receivers = mapOf(toAccept to MemberId(2), toReject to MemberId(3), toWithdraw to MemberId(4))
        clock.now = NOW.plus(Duration.ofHours(48))
        // 끝나기 전에는 세 건 모두 찌를 수 있다.
        receivers.forEach { (id, receiver) ->
            assertActions(me, id, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
            assertActions(receiver, id, CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        }

        responseService.accept(MemberId(2), CoffeeChatRequestId(toAccept), CoffeeChatRequestAcceptRequest(MONDAY_19))
        responseService.reject(
            MemberId(3),
            CoffeeChatRequestId(toReject),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.CUSTOM, detail = REJECT_DETAIL),
        )
        responseService.withdraw(me, CoffeeChatRequestId(toWithdraw))

        // 응답·철회 직후와 시간이 더 지난 뒤 모두 같다.
        listOf(clock.now, NOW.plus(Duration.ofDays(3))).forEach { at ->
            clock.now = at
            receivers.forEach { (id, receiver) ->
                assertNoActions(me, id)
                assertNoActions(receiver, id)
            }
        }
        // 끝난 신청을 찌르려 하면 이미 처리된 신청으로 거절된다. 행동 목록에 없던 것과 맞는다.
        receivers.keys.forEach { id ->
            val thrown = catchThrowable { nudgeService.nudge(me, CoffeeChatRequestId(id)) }
            assertThat(thrown).describedAs("request $id").isInstanceOf(BusinessException::class.java)
            assertThat((thrown as BusinessException).getCode().getCode()).describedAs("request $id").isEqualTo("COFFEE_CHAT_REQUEST-409-08")
        }
        assertThat(fixture.reminderCount("kind = 'NUDGE'")).isZero()
    }

    @Test
    fun `응답 기한이 지나면 찌른 적이 없어도 신청함에서 빠지고 신청 상세와 알림함에도 가능한 행동이 없으며 만료 처리 뒤에도 같다`() {
        val requestId = createService.create(me, body(receiverMemberId = 2)).response.requestId
        val dueAt = NOW.plus(Duration.ofDays(7))
        // 기한 직전에는 두 후보 일시가 이미 지나 받은 회원에게 거절만 남는다.
        clock.now = dueAt.minusNanos(1_000)
        assertActions(me, requestId, CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertActions(MemberId(2), requestId, CoffeeChatRequestAction.REJECT)

        // 기한이 된 순간: 저장된 상태는 아직 대기지만 세 곳 모두 행동이 없다.
        clock.now = dueAt
        assertThat(fixture.requestCount("status = 'PENDING'")).isEqualTo(1)
        assertNoActions(me, requestId)
        assertNoActions(MemberId(2), requestId)

        // 만료 처리가 상태를 바꾸고 만료 알림을 남긴 뒤에도 같다.
        assertThat(scheduleService.expireOverdue()).isEqualTo(1)
        assertThat(fixture.requestCount("status = 'EXPIRED'")).isEqualTo(1)
        assertThat(inbox(me).map { it.type }).contains("REQUEST_EXPIRED")
        assertNoActions(me, requestId)
        assertNoActions(MemberId(2), requestId)
    }

    @Test
    fun `신청함은 신청 시각이 같은 신청이 페이지 경계에 걸려도 빠지거나 겹치지 않는다`() {
        val sameTime = NOW.minusSeconds(300)
        val rows =
            listOf(
                pending(1, 2, NOW.minusSeconds(900)) to NOW.minusSeconds(900),
                pending(1, 3, sameTime) to sameTime,
                pending(4, 1, sameTime) to sameTime,
                pending(5, 1, sameTime) to sameTime,
                pending(6, 1, NOW.minusSeconds(100)) to NOW.minusSeconds(100),
                pending(1, 4, NOW.minusSeconds(50)) to NOW.minusSeconds(50),
                pending(2, 1, NOW.minusSeconds(10)) to NOW.minusSeconds(10),
            )
        val expected =
            rows
                .sortedWith(compareByDescending<Pair<Long, Instant>> { it.second }.thenByDescending { it.first })
                .map { it.first }

        (1..8).forEach { size ->
            val pages = pendingPages(size = size)

            assertThat(pages.flatMap { page -> page.requests.map { it.requestId } }).describedAs("size=$size").containsExactlyElementsOf(expected)
            // 마지막 페이지를 뺀 모든 페이지는 크기만큼 채워진다.
            assertThat(pages.dropLast(1)).describedAs("size=$size").allSatisfy { assertThat(it.requests).hasSize(size) }
            assertThat(pages.map { it.counts.all }).containsOnly(7L)
        }
        // 방향 필터를 걸어도 같은 순서에서 그 방향만 남는다.
        val receivedIds = rows.map { it.first }.filter { id -> fixture.requestCount("coffee_chat_request_id = $id and receiver_member_id = 1") == 1 }
        assertThat(
            pendingPages(filter = CoffeeChatMyRequestDirectionFilter.RECEIVED, size = 1).flatMap { page -> page.requests.map { it.requestId } },
        ).containsExactlyElementsOf(expected.filter { it in receivedIds })
    }

    @Test
    fun `받은 회원이 열어 본 신청은 열람한 것으로 나오고 목록 조회는 신청 행을 바꾸지 않는다`() {
        val seen = pending(1, 2, NOW.minusSeconds(200))
        val unseen = pending(3, 1, NOW.minusSeconds(100))
        responseService.recordFirstView(MemberId(2), CoffeeChatRequestId(seen))
        val before = listOf(seen, unseen).map { fixture.requestRow(it) }

        repeat(2) {
            assertThat(pendingPages().single().requests.map { it.requestId to it.viewedByReceiver })
                .containsExactly(unseen to false, seen to true)
        }
        assertThat(pendingPages(memberId = MemberId(2)).single().requests.single().viewedByReceiver).isTrue()
        upcoming()
        pastPages()
        unmatchedPages()

        assertThat(listOf(seen, unseen).map { fixture.requestRow(it) }).isEqualTo(before)
        assertThat(fixture.requestRow(unseen)["first_viewed_at"]).isNull()
    }

    // ---------- 히스토리: 만남 기록 ----------

    @Test
    fun `만남 기록은 한국 시간의 달 경계로 나뉘고 만난 횟수는 달과 무관하게 전체다`() {
        clock.now = Instant.parse("2027-03-01T00:00:00Z")
        val novemberLast = confirmed(1, 2, Instant.parse("2026-11-30T14:59:59.999999Z"))
        val decemberFirst = confirmed(3, 1, Instant.parse("2026-11-30T15:00:00Z"))
        val decemberLast = confirmed(1, 4, Instant.parse("2026-12-31T14:59:59.999999Z"))
        val januaryFirst = confirmed(5, 1, Instant.parse("2026-12-31T15:00:00Z"))
        // 만남 기록에 들어가지 않는 것: 아직 시작하지 않은 약속, 거절·만료·철회, 다른 회원끼리의 12월 약속
        confirmed(1, 6, Instant.parse("2027-03-05T10:00:00Z"))
        closed("REJECTED", 1, 2, Instant.parse("2026-12-10T10:00:00Z"))
        closed("EXPIRED", 2, 1, Instant.parse("2026-12-11T10:00:00Z"))
        closed("WITHDRAWN", 1, 3, Instant.parse("2026-12-12T10:00:00Z"))
        confirmed(2, 3, Instant.parse("2026-12-15T10:00:00Z"))

        val all = pastPages().single()
        val november = pastPages(month = "2026-11").single()
        val december = pastPages(month = "2026-12").single()
        val january = pastPages(month = "2027-01").single()
        val february = pastPages(month = "2027-02").single()

        assertThat(all.metCount).isEqualTo(4)
        assertThat(all.totalCount).isEqualTo(4)
        assertThat(all.appointments.map { it.requestId }).containsExactly(januaryFirst, decemberLast, decemberFirst, novemberLast)
        assertThat(listOf(november, december, january, february).map { it.metCount }).containsOnly(4L)
        assertThat(november.totalCount).isEqualTo(1)
        assertThat(november.appointments.map { it.requestId }).containsExactly(novemberLast)
        assertThat(december.totalCount).isEqualTo(2)
        assertThat(december.appointments.map { it.requestId }).containsExactly(decemberLast, decemberFirst)
        assertThat(december.appointments.map { it.direction })
            .containsExactly(CoffeeChatRequestDirection.SENT, CoffeeChatRequestDirection.RECEIVED)
        assertThat(december.appointments.map { it.confirmedStartAt })
            .containsExactly(Instant.parse("2026-12-31T14:59:59.999999Z"), Instant.parse("2026-11-30T15:00:00Z"))
        assertThat(december.appointments[1].counterpart.name).isEqualTo("디퍼3")
        assertThat(december.appointments[1].place.name).isEqualTo("카페")
        assertThat(january.totalCount).isEqualTo(1)
        assertThat(january.appointments.map { it.requestId }).containsExactly(januaryFirst)
        assertThat(february.totalCount).isZero()
        assertThat(february.appointments).isEmpty()
        // 성사되지 않은 신청은 만난 횟수와 따로 센다.
        assertThat(unmatchedPages().single().totalCount).isEqualTo(3)
    }

    @Test
    fun `달 안에서도 아직 시작하지 않은 약속은 만남 기록과 건수에 넣지 않는다`() {
        clock.now = Instant.parse("2026-12-15T00:00:00Z")
        val past = confirmed(1, 2, Instant.parse("2026-12-10T10:00:00Z"))
        val upcoming = confirmed(1, 3, Instant.parse("2026-12-20T10:00:00Z"))

        val december = pastPages(month = "2026-12").single()

        assertThat(december.metCount).isEqualTo(1)
        assertThat(december.totalCount).isEqualTo(1)
        assertThat(december.appointments.map { it.requestId }).containsExactly(past)
        assertThat(upcoming().appointments.map { it.requestId }).containsExactly(upcoming)
    }

    @Test
    fun `만남 기록은 달 조건을 유지한 채 페이지를 이어 가고 시작 시각이 같아도 빠뜨리지 않는다`() {
        clock.now = Instant.parse("2027-03-01T00:00:00Z")
        val sameStart = Instant.parse("2026-12-03T10:00:00Z")
        val rows =
            listOf(
                confirmed(1, 2, Instant.parse("2026-12-01T10:00:00Z")) to Instant.parse("2026-12-01T10:00:00Z"),
                confirmed(1, 3, sameStart) to sameStart,
                confirmed(4, 1, sameStart) to sameStart,
                confirmed(5, 1, sameStart) to sameStart,
                confirmed(1, 6, Instant.parse("2026-12-05T10:00:00Z")) to Instant.parse("2026-12-05T10:00:00Z"),
            )
        val november = confirmed(1, 2, Instant.parse("2026-11-10T10:00:00Z"))
        val expected =
            rows
                .sortedWith(compareByDescending<Pair<Long, Instant>> { it.second }.thenByDescending { it.first })
                .map { it.first }

        (1..6).forEach { size ->
            val pages = pastPages(month = "2026-12", size = size)

            assertThat(pages.flatMap { page -> page.appointments.map { it.requestId } }).describedAs("size=$size").containsExactlyElementsOf(expected)
            assertThat(pages.map { it.totalCount }).containsOnly(5L)
            assertThat(pages.map { it.metCount }).containsOnly(6L)
        }
        assertThat(pastPages(size = 4).flatMap { page -> page.appointments.map { it.requestId } })
            .containsExactlyElementsOf(expected + november)
    }

    // ---------- 히스토리: 성사되지 않은 신청 ----------

    @Test
    fun `성사되지 않은 신청은 거절과 철회와 만료와 기한이 지난 대기를 끝난 시각이 늦은 순으로 준다`() {
        val seeded = seedUnmatched()

        val response = unmatchedPages().single()

        assertThat(response.totalCount).isEqualTo(4)
        assertThat(response.requests.map { it.requestId })
            .containsExactly(seeded.overdueReceived, seeded.rejectedSent, seeded.withdrawnReceived, seeded.expiredSent)
        assertThat(response.requests.map { it.status })
            .containsExactly(
                CoffeeChatRequestStatus.EXPIRED,
                CoffeeChatRequestStatus.REJECTED,
                CoffeeChatRequestStatus.WITHDRAWN,
                CoffeeChatRequestStatus.EXPIRED,
            )
        assertThat(response.requests.map { it.direction })
            .containsExactly(
                CoffeeChatRequestDirection.RECEIVED,
                CoffeeChatRequestDirection.SENT,
                CoffeeChatRequestDirection.RECEIVED,
                CoffeeChatRequestDirection.SENT,
            )
        // 받은 신청의 만료는 내가 응답하지 않은 것이고, 보낸 신청의 거절·만료는 상대가 거절했거나 응답하지 않은 것이다.
        assertThat(response.requests.map { it.currentResponder }).containsExactly(true, false, true, false)
        assertThat(response.requests.map { it.closedAt })
            .containsExactly(NOW.minusSeconds(50), NOW.minusSeconds(100), NOW.minusSeconds(200), NOW.minusSeconds(300))
        assertThat(response.requests.map { it.reapplyAvailableAt })
            .containsExactly(
                null,
                NOW.minusSeconds(100).plus(Duration.ofDays(7)),
                null,
                NOW.minusSeconds(300).plus(Duration.ofDays(7)),
            )
        assertThat(response.requests.map { it.counterpart.memberId }).containsExactly(3L, 2L, 4L, 5L)
        // 보낸 신청의 재신청 가능 시각은 상세와 같다.
        listOf(seeded.rejectedSent, seeded.expiredSent).forEach { id ->
            assertThat(response.requests.single { it.requestId == id }.reapplyAvailableAt)
                .isEqualTo(detailService.getDetail(me, CoffeeChatRequestId(id)).reapplyAvailableAt)
        }
    }

    @Test
    fun `만료 배치가 기한이 지난 대기 신청의 상태를 바꿔도 성사되지 않은 신청의 순서와 내용은 그대로다`() {
        val seeded = seedUnmatched()
        val before = unmatchedPages(size = 3)

        fixture.changeStatus(seeded.overdueReceived, "EXPIRED", NOW)
        clock.now = NOW.plusNanos(1_000)

        assertThat(unmatchedPages(size = 3)).isEqualTo(before)
    }

    @Test
    fun `성사되지 않은 신청의 SQL 정렬 값은 도메인이 정한 끝난 시각과 같다`() {
        seedUnmatched()
        closed("REJECTED", 1, 6, NOW.minusSeconds(100))
        closed("WITHDRAWN", 6, 1, NOW.minusSeconds(100))

        val keys = port.findUnmatchedRequests(me, NOW, null, 50)
        val requests = requestPort.findAllByIds(keys.map { it.id }).associateBy { it.requireId() }

        assertThat(keys).hasSize(6)
        assertThat(port.countUnmatchedRequests(me, NOW)).isEqualTo(6)
        keys.forEach { key ->
            val request = requests.getValue(key.id)
            assertThat(key.sortAt).describedAs("${key.id} ${request.status}").isEqualTo(CoffeeChatUnmatchedRequestRule.closedAt(request, NOW))
        }
        assertThat(keys.map { it.sortAt }).isSortedAccordingTo(Comparator.reverseOrder())
    }

    @Test
    fun `성사되지 않은 신청은 끝난 시각이 같은 신청이 페이지 경계에 걸려도 빠지거나 겹치지 않는다`() {
        val sameTime = NOW.minusSeconds(100)
        val rows =
            listOf(
                closed("REJECTED", 1, 2, NOW.minusSeconds(500)) to NOW.minusSeconds(500),
                closed("REJECTED", 1, 3, sameTime) to sameTime,
                closed("WITHDRAWN", 4, 1, sameTime) to sameTime,
                // 만료는 상태가 바뀐 시각이 아니라 응답 기한으로 줄을 선다.
                closed("EXPIRED", 1, 5, NOW.minusSeconds(1), responseDueAt = sameTime) to sameTime,
                pending(6, 1, sameTime.minus(Duration.ofDays(7)), responseDueAt = sameTime) to sameTime,
                closed("WITHDRAWN", 1, 6, NOW.minusSeconds(10)) to NOW.minusSeconds(10),
            )
        val expected =
            rows
                .sortedWith(compareByDescending<Pair<Long, Instant>> { it.second }.thenByDescending { it.first })
                .map { it.first }

        (1..7).forEach { size ->
            val pages = unmatchedPages(size = size)

            assertThat(pages.flatMap { page -> page.requests.map { it.requestId } }).describedAs("size=$size").containsExactlyElementsOf(expected)
            assertThat(pages.map { it.totalCount }).containsOnly(6L)
        }
    }

    // ---------- 목록 사이의 이동과 당사자 ----------

    @Test
    fun `내 신청은 어느 시점에도 네 목록 중 정확히 한 곳에 있고 건수는 목록과 같다`() {
        val a = confirmed(1, 2, NOW.plus(Duration.ofHours(2)))
        val b = confirmed(3, 1, NOW.minus(Duration.ofHours(2)))
        val c = pending(1, 3, NOW.plus(Duration.ofHours(1)).minus(Duration.ofDays(7)), responseDueAt = NOW.plus(Duration.ofHours(1)))
        val d = pending(4, 1, NOW.minus(Duration.ofDays(8)), responseDueAt = NOW.minus(Duration.ofHours(1)))
        val e = closed("REJECTED", 1, 4, NOW.minus(Duration.ofHours(3)))
        val f = closed("WITHDRAWN", 5, 1, NOW.minus(Duration.ofHours(4)))
        val g = closed("EXPIRED", 1, 5, NOW.minus(Duration.ofHours(4)), responseDueAt = NOW.minus(Duration.ofHours(5)))
        val h = pending(6, 1, NOW.plus(Duration.ofHours(3)).minus(Duration.ofDays(7)), responseDueAt = NOW.plus(Duration.ofHours(3)))
        // 이전 기수에 주고받은 신청도 내 기록이다.
        val i = confirmed(1, 6, NOW.minus(Duration.ofDays(200)), cohortId = PREVIOUS_COHORT)
        val others =
            setOf(
                pending(2, 3, NOW.minusSeconds(60)),
                confirmed(2, 3, NOW.plus(Duration.ofDays(1))),
                closed("REJECTED", 4, 5, NOW.minusSeconds(60)),
                confirmed(5, 6, NOW.minus(Duration.ofDays(1))),
            )
        val mine = setOf(a, b, c, d, e, f, g, h, i)

        val atNow = lists(NOW)
        val atFirstDue = lists(NOW.plus(Duration.ofHours(1)))
        val atStart = lists(NOW.plus(Duration.ofHours(2)))
        val muchLater = lists(NOW.plus(Duration.ofDays(10)))
        val boundaries =
            listOf(
                NOW.plus(Duration.ofHours(1)).minusNanos(1_000),
                NOW.plus(Duration.ofHours(2)).minusNanos(1_000),
                NOW.plus(Duration.ofHours(3)).minusNanos(1_000),
                NOW.plus(Duration.ofHours(3)),
            ).map(::lists)

        assertThat(atNow).isEqualTo(Lists(upcoming = setOf(a), pending = setOf(c, h), past = setOf(b, i), unmatched = setOf(d, e, f, g)))
        assertThat(atFirstDue).isEqualTo(Lists(upcoming = setOf(a), pending = setOf(h), past = setOf(b, i), unmatched = setOf(c, d, e, f, g)))
        assertThat(atStart).isEqualTo(Lists(upcoming = emptySet(), pending = setOf(h), past = setOf(a, b, i), unmatched = setOf(c, d, e, f, g)))
        assertThat(muchLater)
            .isEqualTo(Lists(upcoming = emptySet(), pending = emptySet(), past = setOf(a, b, i), unmatched = setOf(c, d, e, f, g, h)))
        (listOf(atNow, atFirstDue, atStart, muchLater) + boundaries).forEach { snapshot ->
            val everything = snapshot.upcoming.toList() + snapshot.pending + snapshot.past + snapshot.unmatched
            assertThat(everything).doesNotHaveDuplicates()
            assertThat(everything.toSet()).isEqualTo(mine)
            assertThat(everything).doesNotContainAnyElementsOf(others)
        }
    }

    @Test
    fun `수락과 거절과 철회가 일어나면 목록이 따라 옮겨 가고 링크는 확정된 약속에만 나간다`() {
        val toAccept = createService.create(me, body(receiverMemberId = 2)).response.requestId
        val toReject = createService.create(me, body(receiverMemberId = 3)).response.requestId
        val toWithdraw = createService.create(me, body(receiverMemberId = 4)).response.requestId
        assertThat(pendingPages().single().counts.sent).isEqualTo(3)
        assertThat(pendingPages(memberId = MemberId(2)).single().requests.map { it.requestId to it.direction })
            .containsExactly(toAccept to CoffeeChatRequestDirection.RECEIVED)
        assertThat(mapper.writeValueAsString(pendingPages())).doesNotContain("open.kakao", "openChatUrl", "story")

        clock.now = NOW.plusSeconds(60)
        responseService.accept(MemberId(2), CoffeeChatRequestId(toAccept), CoffeeChatRequestAcceptRequest(MONDAY_19))
        clock.now = NOW.plusSeconds(120)
        responseService.reject(
            MemberId(3),
            CoffeeChatRequestId(toReject),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.CUSTOM, detail = REJECT_DETAIL),
        )
        clock.now = NOW.plusSeconds(180)
        responseService.withdraw(me, CoffeeChatRequestId(toWithdraw))

        val pending = pendingPages().single()
        assertThat(pending.requests).isEmpty()
        assertThat(pending.counts.all).isZero()
        val mine = upcoming().appointments.single()
        val theirs = upcoming(MemberId(2)).appointments.single()
        assertThat(mine.requestId).isEqualTo(toAccept)
        assertThat(mine.confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(mine.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(mine.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        assertThat(theirs.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(theirs.counterpart.memberId).isEqualTo(1L)
        assertThat(theirs.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        val unmatched = unmatchedPages().single()
        assertThat(unmatched.requests.map { Triple(it.requestId, it.status, it.closedAt) })
            .containsExactly(
                Triple(toWithdraw, CoffeeChatRequestStatus.WITHDRAWN, NOW.plusSeconds(180)),
                Triple(toReject, CoffeeChatRequestStatus.REJECTED, NOW.plusSeconds(120)),
            )
        assertThat(unmatched.requests.map { it.reapplyAvailableAt })
            .containsExactly(null, NOW.plusSeconds(120).plus(Duration.ofDays(7)))
        val rejecter = unmatchedPages(memberId = MemberId(3)).single()
        assertThat(rejecter.requests.single().currentResponder).isTrue()
        assertThat(rejecter.requests.single().reapplyAvailableAt).isNull()
        // 거절 사유는 저장되지만 거절한 회원에게도 목록으로는 나가지 않고, 링크는 예정된 약속 밖으로 나가지 않는다.
        assertThat(fixture.requestRow(toReject)["reject_reason_detail"]).isEqualTo(REJECT_DETAIL)
        listOf(unmatched, rejecter, pending, pastPages().single()).forEach {
            assertThat(mapper.writeValueAsString(it)).doesNotContain(REJECT_DETAIL, "CUSTOM", "open.kakao", "openChatUrl", "story")
        }
        assertThat(pastPages().single().metCount).isZero()

        // 약속 시작 시각이 되면 만남 기록으로 넘어가고 만난 횟수에 들어간다.
        clock.now = FIRST_PROPOSED_AT
        assertThat(upcoming().appointments).isEmpty()
        val met = pastPages().single()
        assertThat(met.metCount).isEqualTo(1)
        assertThat(met.appointments.single().requestId).isEqualTo(toAccept)
        assertThat(mapper.writeValueAsString(met)).doesNotContain("open.kakao", "openChatUrl")
        assertThat(pastPages(memberId = MemberId(2)).single().metCount).isEqualTo(1)
        assertThat(pastPages(memberId = MemberId(3)).single().metCount).isZero()
    }

    @Test
    fun `신청이 없는 회원은 모든 목록이 비어 있고 건수가 0 이다`() {
        pending(2, 3, NOW.minusSeconds(60))
        confirmed(2, 3, NOW.plus(Duration.ofDays(1)))
        confirmed(4, 5, NOW.minus(Duration.ofDays(1)))
        closed("REJECTED", 5, 6, NOW.minusSeconds(60))

        val upcoming = upcoming()
        val pending = pendingPages().single()
        val past = pastPages().single()
        val unmatched = unmatchedPages().single()

        assertThat(upcoming.totalCount).isZero()
        assertThat(upcoming.appointments).isEmpty()
        assertThat(listOf(pending.counts.all, pending.counts.received, pending.counts.sent)).containsOnly(0L)
        assertThat(pending.requests).isEmpty()
        assertThat(past.metCount).isZero()
        assertThat(past.totalCount).isZero()
        assertThat(past.appointments).isEmpty()
        assertThat(pastPages(month = "2026-12").single().totalCount).isZero()
        assertThat(unmatched.totalCount).isZero()
        assertThat(unmatched.requests).isEmpty()
        assertThat(listOf(pending.nextCursor, past.nextCursor, unmatched.nextCursor)).containsOnlyNulls()
    }

    @Test
    fun `다른 회원의 커서를 보내도 내 신청만 읽는다`() {
        val mine = pending(1, 2, NOW.minusSeconds(500))
        repeat(3) { pending(3, 4, NOW.minusSeconds(100L + it)) }
        val othersCursor = requireNotNull(service.getPendingRequests(MemberId(3), CoffeeChatMyRequestDirectionFilter.ALL, null, 1).nextCursor)

        val page = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, othersCursor, 20)

        assertThat(page.requests.map { it.requestId }).containsExactly(mine)
        assertThat(page.counts.all).isEqualTo(1)
    }

    // ---------- 상대 표시 정보 ----------

    @Test
    fun `상대가 탈퇴했거나 현재 기수 활동 회원이 아니거나 파트가 없어도 목록에 남고 회원 행의 지금 이름을 준다`() {
        // 7: 어느 기수에도 속하지 않은 회원, 8: 파트가 없는 회원, 9: 이전 기수에만 속한 회원
        fixture.deepers.member(7, part = "IOS", name = "기수없음")
        fixture.deepers.member(8, part = null, name = "파트없음")
        fixture.deepers.member(9, part = "ANDROID", name = "이전기수")
        fixture.deepers.join(9, PREVIOUS_COHORT)
        val upcoming = confirmed(7, 1, NOW.plus(Duration.ofDays(1)))
        val pending = pending(1, 8, NOW.minusSeconds(60))
        val past = confirmed(1, 9, NOW.minus(Duration.ofDays(30)), cohortId = PREVIOUS_COHORT)
        val pastWithWithdrawn = confirmed(2, 1, NOW.minus(Duration.ofDays(1)))
        val rejected = closed("REJECTED", 1, 2, NOW.minusSeconds(60))
        // 2 는 신청이 끝난 뒤 이름을 바꾸고 탈퇴했다.
        jdbc.update("update members set name = '바뀐이름' where member_id = 2")
        fixture.markWithdrawn(2, NOW.minusSeconds(10))

        val upcomingItem = upcoming().appointments.single()
        val pendingItem = pendingPages().single().requests.single()
        val pastItems = pastPages().single()
        val unmatchedItem = unmatchedPages().single().requests.single()

        assertThat(upcomingItem.requestId).isEqualTo(upcoming)
        assertThat(upcomingItem.counterpart.name).isEqualTo("기수없음")
        assertThat(upcomingItem.counterpart.part).isEqualTo(MemberPart.IOS)
        assertThat(pendingItem.requestId).isEqualTo(pending)
        assertThat(pendingItem.counterpart.memberId).isEqualTo(8L)
        assertThat(pendingItem.counterpart.name).isEqualTo("파트없음")
        assertThat(pendingItem.counterpart.part).isNull()
        assertThat(pastItems.metCount).isEqualTo(2)
        assertThat(pastItems.appointments.map { it.requestId }).containsExactly(pastWithWithdrawn, past)
        assertThat(pastItems.appointments.map { it.counterpart.name }).containsExactly("바뀐이름", "이전기수")
        assertThat(pastItems.appointments[1].counterpart.part).isEqualTo(MemberPart.ANDROID)
        assertThat(unmatchedItem.requestId).isEqualTo(rejected)
        assertThat(unmatchedItem.counterpart.memberId).isEqualTo(2L)
        assertThat(unmatchedItem.counterpart.name).isEqualTo("바뀐이름")
        assertThat(unmatchedItem.counterpart.part).isEqualTo(MemberPart.DESIGN)
        // 탈퇴한 회원 본인의 목록에도 기록은 남는다(권한 확인은 컨트롤러가 한다).
        assertThat(pastPages(memberId = MemberId(2)).single().metCount).isEqualTo(1)
    }

    // ---------- 조회 수와 인덱스 ----------

    @Test
    fun `목록 조회는 페이지의 항목 수와 무관하게 같은 수의 SQL 을 실행한다`() {
        (2L..6L).forEach { other ->
            repeat(4) { n ->
                pending(1, other, NOW.minusSeconds(1_000 + other * 10 + n))
                confirmed(other, 1, NOW.plus(Duration.ofDays(other * 10 + n)))
                confirmed(1, other, NOW.minus(Duration.ofDays(other * 10 + n)))
                closed("REJECTED", other, 1, NOW.minusSeconds(2_000 + other * 10 + n))
            }
        }
        val statements = mutableListOf<String>()
        val capturing = capturing(statements)
        val counted =
            CoffeeChatMyRequestQueryService(
                CoffeeChatMyRequestRepository(capturing),
                CoffeeChatRequestRepository(capturing),
                CoffeeChatRequestActionResolver(CoffeeChatRequestReminderRepository(capturing)),
                clock,
            )

        fun count(action: () -> Unit): Int {
            statements.clear()
            action()
            return statements.size
        }

        val pendingOne = count { counted.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 1) }
        val pendingTwenty = count { assertThat(counted.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20).requests).hasSize(20) }
        val pastOne = count { counted.getPastAppointments(me, null, null, 1) }
        val pastTwenty = count { assertThat(counted.getPastAppointments(me, null, null, 20).appointments).hasSize(20) }
        val unmatchedOne = count { counted.getUnmatchedRequests(me, null, 1) }
        val unmatchedTwenty = count { assertThat(counted.getUnmatchedRequests(me, null, 20).requests).hasSize(20) }
        val upcomingOne = count { counted.getUpcomingAppointments(me, null, 1) }
        val upcomingTwenty = count { assertThat(counted.getUpcomingAppointments(me, null, 20).appointments).hasSize(20) }

        assertThat(pendingTwenty).isEqualTo(pendingOne)
        assertThat(pastTwenty).isEqualTo(pastOne)
        assertThat(unmatchedTwenty).isEqualTo(unmatchedOne)
        assertThat(upcomingTwenty).isEqualTo(upcomingOne)
        // 건수 1 + 페이지의 신청 ID 1 + 신청(회차 포함) 1 + 상대 회원 1. 찌를 조건이 되는 신청이 없으면 찌른 기록은 읽지 않는다.
        assertThat(listOf(upcomingOne, pendingOne, pastOne, unmatchedOne)).containsOnly(4)

        // 찌를 조건이 되는 신청이 있으면 신청함은 찌른 기록을 한 번 더 읽는다. 그 수도 페이지의 항목 수와 무관하다.
        clock.now = NOW.plus(Duration.ofHours(48))
        // 맨 앞의 한 건은 이미 찔러 둔다. 나머지 열아홉 건은 찌를 수 있다.
        val newest = counted.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 1).requests.single().requestId
        nudgeService.nudge(me, CoffeeChatRequestId(newest))
        val nudgeableOne = count { counted.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 1) }
        val nudgeableTwenty =
            count {
                val page = counted.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20).requests
                assertThat(page.map { CoffeeChatRequestAction.NUDGE in it.availableActions }).isEqualTo(listOf(false) + List(19) { true })
            }
        assertThat(listOf(nudgeableOne, nudgeableTwenty)).containsOnly(5)
        assertThat(statements.last()).contains("coffee_chat_request_reminders")
    }

    @Test
    fun `목록과 건수 조회는 회원이 앞에 오는 기존 인덱스로 읽는다`() {
        // 다른 회원들의 신청이 많이 쌓인 상태에서 한 회원의 목록을 읽는다.
        val statuses = listOf("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        (0 until 400).forEach { n ->
            val requester = 2L + (n % 5)
            val receiver = 2L + ((n + 1 + n / 5) % 5)
            if (requester != receiver) {
                val status = statuses[n % statuses.size]
                fixture.request(
                    requesterId = requester,
                    receiverId = receiver,
                    status = status,
                    requestedAt = NOW.minusSeconds(10_000L + n),
                    confirmedStartAt = NOW.plusSeconds(n * 3_600L - 720_000L).takeIf { status == "CONFIRMED" },
                )
            }
        }
        pending(1, 2, NOW.minusSeconds(60))
        pending(3, 1, NOW.minusSeconds(50))
        confirmed(1, 4, NOW.plus(Duration.ofDays(1)))
        confirmed(5, 1, NOW.minus(Duration.ofDays(1)))
        closed("REJECTED", 1, 6, NOW.minusSeconds(40))
        jdbc.execute("analyze table coffee_chat_requests")
        val statements = mutableListOf<String>()
        val repository = CoffeeChatMyRequestRepository(capturing(statements))
        val december = requireNotNull(CoffeeChatHistoryMonth.parseOrNull("2026-12"))

        repository.countUpcomingAppointments(me, NOW)
        repository.findUpcomingAppointments(me, NOW, null, 21)
        repository.countPendingRequests(me, NOW)
        repository.findPendingRequests(me, null, NOW, null, 21)
        repository.findPendingRequests(me, CoffeeChatRequestDirection.RECEIVED, NOW, null, 21)
        repository.countPastAppointments(me, NOW, december)
        repository.findPastAppointments(me, NOW, december, null, 21)
        repository.countUnmatchedRequests(me, NOW)
        repository.findUnmatchedRequests(me, NOW, null, 21)

        assertThat(statements).hasSize(9)
        statements.forEach { sql ->
            val plan = jdbc.queryForList("explain $sql").filter { it["table"] == "coffee_chat_requests" }

            assertThat(plan).describedAs(sql).isNotEmpty()
            plan.forEach { row ->
                assertThat(row["type"]?.toString()).describedAs("$sql\n$row").isNotIn("ALL", "index")
                assertThat(row["key"]?.toString()).describedAs("$sql\n$row").isIn(MEMBER_LEADING_INDEXES)
            }
        }
    }

    private data class Lists(
        val upcoming: Set<Long>,
        val pending: Set<Long>,
        val past: Set<Long>,
        val unmatched: Set<Long>,
    )

    /** [at] 시점의 네 목록을 끝 페이지까지 읽는다. 건수가 목록과 같은지도 여기서 확인한다. */
    private fun lists(at: Instant): Lists {
        clock.now = at
        val upcoming = upcomingPages(size = 2)
        val pending = pendingPages(size = 2)
        val received = pendingPages(filter = CoffeeChatMyRequestDirectionFilter.RECEIVED, size = 2).flatMap { it.requests }
        val sent = pendingPages(filter = CoffeeChatMyRequestDirectionFilter.SENT, size = 2).flatMap { it.requests }
        val past = pastPages(size = 2)
        val unmatched = unmatchedPages(size = 2)
        val pendingIds = pending.flatMap { page -> page.requests.map { it.requestId } }
        val pastIds = past.flatMap { page -> page.appointments.map { it.requestId } }
        val unmatchedIds = unmatched.flatMap { page -> page.requests.map { it.requestId } }
        val upcomingIds = upcoming.flatMap { page -> page.appointments.map { it.requestId } }

        assertThat(upcoming.map { it.totalCount }).containsOnly(upcomingIds.size.toLong())
        assertThat(pending.map { it.counts.all }).containsOnly(pendingIds.size.toLong())
        assertThat(pending.map { it.counts.received }).containsOnly(received.size.toLong())
        assertThat(pending.map { it.counts.sent }).containsOnly(sent.size.toLong())
        assertThat((received + sent).map { it.requestId }).containsExactlyInAnyOrderElementsOf(pendingIds)
        assertThat(past.map { it.metCount }).containsOnly(pastIds.size.toLong())
        assertThat(past.map { it.totalCount }).containsOnly(pastIds.size.toLong())
        assertThat(unmatched.map { it.totalCount }).containsOnly(unmatchedIds.size.toLong())
        listOf(upcomingIds, pendingIds, pastIds, unmatchedIds).forEach { assertThat(it).doesNotHaveDuplicates() }
        return Lists(
            upcoming = upcomingIds.toSet(),
            pending = pendingIds.toSet(),
            past = pastIds.toSet(),
            unmatched = unmatchedIds.toSet(),
        )
    }

    private class UnmatchedSeed(
        val rejectedSent: Long,
        val withdrawnReceived: Long,
        val expiredSent: Long,
        val overdueReceived: Long,
    )

    /** 성사되지 않은 신청 네 가지와, 거기에 들어가지 않는 내 신청·다른 회원끼리의 신청을 넣는다. */
    private fun seedUnmatched(): UnmatchedSeed {
        val seed =
            UnmatchedSeed(
                rejectedSent = closed("REJECTED", 1, 2, NOW.minusSeconds(100)),
                withdrawnReceived = closed("WITHDRAWN", 4, 1, NOW.minusSeconds(200)),
                // 배치가 상태를 바꾼 시각(10초 전)이 아니라 응답 기한(300초 전)이 끝난 시각이다.
                expiredSent = closed("EXPIRED", 1, 5, NOW.minusSeconds(10), responseDueAt = NOW.minusSeconds(300)),
                overdueReceived = pending(3, 1, NOW.minusSeconds(50).minus(Duration.ofDays(7)), responseDueAt = NOW.minusSeconds(50)),
            )
        pending(1, 6, NOW.minusSeconds(60))
        confirmed(1, 3, NOW.minus(Duration.ofDays(1)))
        confirmed(6, 1, NOW.plus(Duration.ofDays(1)))
        closed("REJECTED", 2, 3, NOW.minusSeconds(60))
        closed("WITHDRAWN", 5, 6, NOW.minusSeconds(60))
        pending(4, 5, NOW.minus(Duration.ofDays(8)), responseDueAt = NOW.minus(Duration.ofDays(1)))
        return seed
    }

    /** 예정된 약속의 첫 페이지(기본 크기). 한 페이지에 다 들어오는 테스트에서 쓴다. */
    private fun upcoming(memberId: MemberId = me): CoffeeChatUpcomingAppointmentsResponse = service.getUpcomingAppointments(memberId, null, 20)

    private fun upcomingPages(
        memberId: MemberId = me,
        size: Int = 20,
    ): List<CoffeeChatUpcomingAppointmentsResponse> = pages({ service.getUpcomingAppointments(memberId, it, size) }, { it.hasNext }, { it.nextCursor })

    /**
     * [rows](신청 ID 와 [MICRO_BASE] 로부터의 마이크로초)를 한 건씩 읽은 결과가 정렬 값 → 신청 ID 순서와 정확히 같은지 본다.
     * 페이지는 서비스가 내려준 nextCursor 를 그대로 다음 요청에 넘겨 읽은 것이다([pages]). 커서에 담긴 시각이 그 페이지 마지막 항목의
     * 마이크로초 값과 같은지도 확인해, 커서를 만들고 풀고 DATETIME(6) 과 비교하는 왕복에서 자릿수가 잘리지 않음을 본다.
     */
    private fun assertMicrosecondWalk(
        rows: List<Pair<Long, Long>>,
        newestFirst: Boolean,
        pages: List<List<Pair<Long, Instant>>>,
        cursors: List<String?>,
    ) {
        val ascending = compareBy<Pair<Long, Long>> { it.second }.thenBy { it.first }
        val expected = rows.sortedWith(if (newestFirst) ascending.reversed() else ascending)
        val items = pages.flatten()

        assertThat(pages).allSatisfy { assertThat(it).hasSize(1) }
        assertThat(items.map { it.first }).doesNotHaveDuplicates().containsExactlyElementsOf(expected.map { it.first })
        assertThat(items.map { it.second }).containsExactlyElementsOf(expected.map { MICRO_BASE.plusNanos(it.second * 1_000) })
        assertThat(cursors.last()).isNull()
        cursors.dropLast(1).forEachIndexed { index, cursor ->
            val key = CoffeeChatMyRequestCursorCodec.decode(requireNotNull(cursor))
            assertThat(key.id.value).isEqualTo(expected[index].first)
            assertThat(key.sortAt).isEqualTo(MICRO_BASE.plusNanos(expected[index].second * 1_000))
        }
    }

    private fun pendingPages(
        memberId: MemberId = me,
        filter: CoffeeChatMyRequestDirectionFilter = CoffeeChatMyRequestDirectionFilter.ALL,
        size: Int = 20,
    ): List<CoffeeChatPendingRequestsResponse> = pages({ service.getPendingRequests(memberId, filter, it, size) }, { it.hasNext }, { it.nextCursor })

    private fun pastPages(
        memberId: MemberId = me,
        month: String? = null,
        size: Int = 20,
    ): List<CoffeeChatPastAppointmentsResponse> = pages({ service.getPastAppointments(memberId, month, it, size) }, { it.hasNext }, { it.nextCursor })

    private fun unmatchedPages(
        memberId: MemberId = me,
        size: Int = 20,
    ): List<CoffeeChatUnmatchedRequestsResponse> = pages({ service.getUnmatchedRequests(memberId, it, size) }, { it.hasNext }, { it.nextCursor })

    /** 첫 페이지부터 다음 페이지가 없을 때까지 읽는다. 다음 페이지가 있을 때만 커서가 내려오는지도 확인한다. */
    private fun <P> pages(
        fetch: (cursor: String?) -> P,
        hasNext: (P) -> Boolean,
        nextCursor: (P) -> String?,
    ): List<P> {
        val pages = mutableListOf<P>()
        var cursor: String? = null
        do {
            val page = fetch(cursor)
            assertThat(nextCursor(page) != null).isEqualTo(hasNext(page))
            pages += page
            cursor = nextCursor(page)
            check(pages.size <= MAX_PAGES) { "페이지가 끝나지 않는다" }
        } while (cursor != null)
        return pages
    }

    /**
     * 같은 시각에 [viewer] 가 본 신청함·신청 상세·알림함의 가능한 행동이 모두 [expected] 다(순서 포함).
     * 신청함에 그 신청이 없거나, [viewer] 의 알림함에 그 신청을 가리키는 알림이 없으면 실패한다.
     * 알림함은 그 신청을 가리키는 알림이 여러 건이면 모두 같아야 한다.
     */
    private fun assertActions(
        viewer: MemberId,
        requestId: Long,
        vararg expected: CoffeeChatRequestAction,
    ) {
        val label = "viewer ${viewer.value} request $requestId at ${clock.now}"
        val listed =
            service
                .getPendingRequests(viewer, CoffeeChatMyRequestDirectionFilter.ALL, null, 50)
                .requests
                .single { it.requestId == requestId }
                .availableActions
        assertThat(listed).describedAs(label).containsExactly(*expected)
        assertThat(detailService.getDetail(viewer, CoffeeChatRequestId(requestId)).availableActions)
            .describedAs(label)
            .isEqualTo(listed)
        assertThat(inboxActions(viewer, requestId)).describedAs(label).isNotEmpty().containsOnly(listed.map { it.name })
    }

    /** [viewer] 의 신청함에 그 신청이 없고, 신청 상세와 그 신청을 가리키는 알림함 알림 모두 가능한 행동이 없다. */
    private fun assertNoActions(
        viewer: MemberId,
        requestId: Long,
    ) {
        val label = "viewer ${viewer.value} request $requestId at ${clock.now}"
        val pending = service.getPendingRequests(viewer, CoffeeChatMyRequestDirectionFilter.ALL, null, 50)
        assertThat(pending.requests.map { it.requestId }).describedAs(label).doesNotContain(requestId)
        assertThat(detailService.getDetail(viewer, CoffeeChatRequestId(requestId)).availableActions).describedAs(label).isEmpty()
        assertThat(inboxActions(viewer, requestId)).describedAs(label).isNotEmpty().containsOnly(emptyList())
    }

    /** [viewer] 의 알림함(커피챗 영역 첫 페이지)에서 그 신청을 가리키는 알림마다의 가능한 행동. */
    private fun inboxActions(
        viewer: MemberId,
        requestId: Long,
    ): List<List<String>> =
        inbox(viewer)
            .filter { it.targetType == "COFFEE_CHAT_REQUEST" && it.targetId == requestId }
            .map { it.availableActions }

    private fun inbox(memberId: MemberId) =
        inboxQueries
            .getNotifications(memberId, InboxNotificationArea.COFFEE_CHAT, InboxNotificationFilter.ALL, null, 50)
            .notifications

    private fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant,
        responseDueAt: Instant = requestedAt.plus(Duration.ofDays(7)),
    ): Long = fixture.request(requesterId, receiverId, requestedAt = requestedAt, responseDueAt = responseDueAt)

    private fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
        cohortId: Long = CURRENT_COHORT,
    ): Long =
        fixture.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = "CONFIRMED",
            requestedAt = startAt.minus(Duration.ofDays(5)),
            statusChangedAt = startAt.minus(Duration.ofDays(4)),
            cohortId = cohortId,
            confirmedStartAt = startAt,
        )

    /** 거절·철회·만료로 저장된 신청. [changedAt] 은 그 상태가 된 시각이다. */
    private fun closed(
        status: String,
        requesterId: Long,
        receiverId: Long,
        changedAt: Instant,
        responseDueAt: Instant? = null,
    ): Long {
        val requestedAt = (responseDueAt ?: changedAt).minus(Duration.ofDays(7))
        return fixture.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = requestedAt,
            statusChangedAt = changedAt,
            responseDueAt = responseDueAt ?: requestedAt.plus(Duration.ofDays(7)),
        )
    }

    private fun confirmedIdOf(
        requesterId: Long,
        receiverId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "select coffee_chat_request_id from coffee_chat_requests " +
                    "where requester_member_id = ? and receiver_member_id = ? and status = 'CONFIRMED'",
                Long::class.java,
                requesterId,
                receiverId,
            ),
        )

    /** 실행하는 SQL 을 값이 채워진 문자열로 [statements] 에 남기는 jOOQ 컨텍스트. 연결과 설정은 운영 빈과 같다. */
    private fun capturing(statements: MutableList<String>): DSLContext =
        DSL.using(
            dsl.configuration().derive(
                DefaultExecuteListenerProvider(
                    object : ExecuteListener {
                        override fun executeStart(ctx: ExecuteContext) {
                            statements += ctx.query()?.getSQL(ParamType.INLINED) ?: ctx.sql().orEmpty()
                        }
                    },
                ),
            ),
        )

    companion object {
        /** 2026-12-29(화) 12:00 KST. 다음 월요일(2027-01-04) 19:00, 20:00 이 기본 후보 일시다. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val REJECT_DETAIL = "이번 달은 일정이 꽉 찼어요"
        private const val MAX_PAGES = 100

        /** 마이크로초 자리가 0 이 아닌 기준 시각. 초 단위로 잘리면 아래 행들이 모두 같은 값이 된다. */
        private val MICRO_BASE: Instant = Instant.parse("2026-12-20T10:00:00.123456Z")

        /**
         * [MICRO_BASE] 로부터의 마이크로초. 같은 마이크로초에 ID 만 다른 행(0 이 셋, 2 가 둘)과 1 마이크로초씩 차이인 행(-1, 0, 1, 2)을
         * 섞고, 넣는 순서(ID 순서)가 시각 순서와 어긋나게 둔다. 마지막은 초 자리가 넘어가는 값이다.
         */
        private val MICRO_OFFSETS = listOf(1L, 0L, 2L, 0L, -1L, 2L, 0L, 876_544L, -123_456L)

        /** 신청 테이블에서 신청자 또는 받은 회원이 맨 앞 컬럼인 인덱스. 모두 이전 배포 SQL 이 만든 것이다. */
        private val MEMBER_LEADING_INDEXES =
            listOf(
                "uk_coffee_chat_requests_requester_request_key",
                "idx_coffee_chat_requests_requester_status_receiver",
                "idx_coffee_chat_requests_requester_confirmed_start",
                "idx_coffee_chat_requests_receiver_cohort_status",
                "idx_coffee_chat_requests_receiver_confirmed_start",
            )

        // 배포 DDL 로 다시 만드는 일은 클래스마다 한 번만 한다.
        private var deploymentTablesReady = false

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /** 외래키를 남겨 두지 않는다. 재생성이 성공했는지와 무관하게 항상 실행된다. */
        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) {
            deploymentTablesReady = false
            CoffeeChatRequestMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
