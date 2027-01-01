package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.request.CoffeeChatRequestMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 실제 MySQL(배포 DDL)에서 두 당사자의 회원 행 잠금이 같은 신청의 수락·거절·철회·열람, 같은 회원이 낀 서로 다른 신청의 수락,
 * 회원 영구 삭제를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 요청이 InnoDB 잠금 대기에 들어간 것을 확인하고,
 *   앞 트랜잭션을 끝낸 뒤 두 번째 요청의 결과와 최종 상태를 본다. 순차 실행으로는 통과할 수 없다.
 *   두 번째 요청은 서비스가 선언한 격리 수준으로 실행되므로, 잠금을 기다린 뒤에 앞 트랜잭션의 커밋을 실제로 읽는지도 함께 드러난다.
 * - 반복 경합 테스트: 여러 스레드가 동시에 요청해도 한 신청은 한 번만 처리되고 같은 시각의 약속은 하나만 확정되는지 본다.
 *   업무 규칙으로 거절된 요청 외의 실패(교착, 잠금 대기 초과, 외래키 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatRequestResponseConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatRequestResponseService

    @Autowired lateinit var commandService: CoffeeChatRequestCommandService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var memberProfiles: MemberProfilePersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture
    private lateinit var pool: ExecutorService

    private val requester = MemberId(1)
    private val receiver = MemberId(2)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatRequestMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..MEMBER_COUNT).forEach { fixture.deeper(it) }
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    // ---------- 같은 신청의 수락 대 거절 ----------

    @Test
    fun `수락이 커밋되기 전에 온 거절은 회원 행에서 기다렸다가 다시 읽어 409 로 끝나고 사유를 남기지 않는다`() {
        val id = request(1, 2)

        val accept = holdOpen { service.accept(receiver, id, accept()) }
        val reject = pool.submit(Callable { runCatching { service.reject(receiver, id, reject("늦게 온 거절")) } })
        assertWaitingForLock(reject, "거절")
        // 수락이 아직 커밋되지 않아 밖에서는 대기로 보인다. 거절이 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("PENDING")

        assertThat(accept.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

        assertCode(reject.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), PROCESSED, "거절")
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("CONFIRMED")
        assertThat(row["confirmed_start_at"]).isEqualTo("2027-01-04 10:00:00.000000")
        assertThat(row["reject_reason"]).isNull()
        assertThat(row["reject_reason_detail"]).isNull()
        assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
    }

    @Test
    fun `거절이 커밋되기 전에 온 수락은 회원 행에서 기다렸다가 다시 읽어 409 로 끝나고 확정하지 않는다`() {
        val id = request(1, 2)

        val reject = holdOpen { service.reject(receiver, id, reject("먼저 온 거절")) }
        val accept = pool.submit(Callable { runCatching { service.accept(receiver, id, accept()) } })
        assertWaitingForLock(accept, "수락")
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("PENDING")

        assertThat(reject.commit().status).isEqualTo(CoffeeChatRequestStatus.REJECTED)

        assertCode(accept.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), PROCESSED, "수락")
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("REJECTED")
        assertThat(row["confirmed_start_at"]).isNull()
        assertThat(row["reject_reason_detail"]).isEqualTo("먼저 온 거절")
        assertThat(notificationTypes()).containsExactly("1 REQUEST_REJECTED")
    }

    // ---------- 같은 신청의 수락 대 철회 ----------

    @Test
    fun `수락이 커밋되기 전에 온 철회는 회원 행에서 기다렸다가 다시 읽어 409 로 끝나고 확정을 되돌리지 않는다`() {
        val id = request(1, 2)

        val accept = holdOpen { service.accept(receiver, id, accept()) }
        val withdraw = pool.submit(Callable { runCatching { service.withdraw(requester, id) } })
        assertWaitingForLock(withdraw, "철회")
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("PENDING")

        assertThat(accept.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

        assertCode(withdraw.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), PROCESSED, "철회")
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("CONFIRMED")
        assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
    }

    @Test
    fun `철회가 커밋되기 전에 온 수락은 회원 행에서 기다렸다가 다시 읽어 409 로 끝나고 확정하지 않는다`() {
        val id = request(1, 2)

        val withdraw = holdOpen { service.withdraw(requester, id) }
        val accept = pool.submit(Callable { runCatching { service.accept(receiver, id, accept()) } })
        assertWaitingForLock(accept, "수락")
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("PENDING")

        assertThat(withdraw.commit().status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)

        assertCode(accept.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), PROCESSED, "수락")
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("WITHDRAWN")
        assertThat(row["confirmed_start_at"]).isNull()
        assertThat(notificationTypes()).containsExactly("2 REQUEST_WITHDRAWN")
    }

    @Test
    fun `같은 신청에 수락 거절 철회 열람이 동시에 와도 하나만 처리되고 교착 없이 모두 끝난다`() {
        val winners = mutableMapOf<String, Int>()

        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = request(1, 2)

            val results =
                runConcurrently<Any>(6) { index ->
                    when (index) {
                        0 -> service.accept(receiver, id, accept(MONDAY_19))
                        1 -> service.accept(receiver, id, accept(MONDAY_20))
                        2 -> service.reject(receiver, id, reject("동시 거절"))
                        3 -> service.withdraw(requester, id)
                        else -> service.recordFirstView(receiver, id)
                    }
                }

            // 열람 기록은 언제나 성공한다(이미 끝난 신청이면 아무것도 하지 않는다).
            results.drop(4).forEach { assertThat(it.exceptionOrNull()).describedAs("round $round 열람").isNull() }
            val outcomes = outcomes(results.take(4), "round $round")
            assertThat(outcomes.count { it == DONE }).describedAs("round $round 처리된 요청 수: $outcomes").isEqualTo(1)
            assertThat(outcomes.filter { it != DONE }).describedAs("round $round").containsOnly(PROCESSED)
            val row = fixture.requestRow(id.value)
            val expected =
                when (outcomes.indexOf(DONE)) {
                    0 -> Triple("CONFIRMED", "2027-01-04 10:00:00.000000", null)
                    1 -> Triple("CONFIRMED", "2027-01-04 11:00:00.000000", null)
                    2 -> Triple("REJECTED", null, "동시 거절")
                    else -> Triple("WITHDRAWN", null, null)
                }
            assertThat(Triple(row["status"], row["confirmed_start_at"], row["reject_reason_detail"])).describedAs("round $round").isEqualTo(expected)
            winners.merge(row["status"].toString(), 1, Int::plus)
            // 상태를 바꾼 요청의 알림만 있다. 열람 알림은 열람이 먼저 잠갔을 때만 한 건 있다.
            val types = notificationTypes()
            val viewed = types.count { it == "1 REQUEST_VIEWED" }
            assertThat(viewed).describedAs("round $round 열람 알림").isLessThanOrEqualTo(1)
            assertThat(viewed).describedAs("round $round 열람 시각과 알림").isEqualTo(if (row["first_viewed_at"] == null) 0 else 1)
            assertThat(types.filter { it != "1 REQUEST_VIEWED" })
                .describedAs("round $round 알림")
                .containsExactlyInAnyOrderElementsOf(
                    when (row["status"]) {
                        "CONFIRMED" -> listOf("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
                        "REJECTED" -> listOf("1 REQUEST_REJECTED")
                        else -> listOf("2 REQUEST_WITHDRAWN")
                    },
                )
        }

        println("[coffee-chat-response] 수락·거절·철회 경합 ${RACE_ROUNDS}회: $winners")
        assertThat(winners.values.sum()).isEqualTo(RACE_ROUNDS)
    }

    @Test
    fun `같은 후보로 동시에 수락하면 모두 같은 확정 상태를 돌려받고 알림은 한 번만 생긴다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = request(1, 2)

            val results = runConcurrently(4) { service.accept(receiver, id, accept(MONDAY_19)) }

            results.forEachIndexed { index, result -> assertThat(result.exceptionOrNull()).describedAs("round $round 요청 $index").isNull() }
            assertThat(results.map { it.getOrThrow() }.distinct()).describedAs("round $round 응답").hasSize(1)
            assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("CONFIRMED")
            assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
        }
    }

    // ---------- 같은 회원이 낀 서로 다른 신청의 수락 ----------

    @Test
    fun `같은 회원이 받은 두 신청을 같은 시각으로 수락하면 뒤 요청은 회원 행에서 기다렸다가 앞의 확정을 읽고 409 로 끝난다`() {
        val first = request(1, 2)
        val second = request(3, 2)

        val accepted = holdOpen { service.accept(receiver, first, accept(MONDAY_19)) }
        val late = pool.submit(Callable { runCatching { service.accept(receiver, second, accept(MONDAY_19)) } })
        assertWaitingForLock(late, "둘째 수락")
        // 첫 확정이 아직 커밋되지 않아 밖에서는 확정된 약속이 없다. 기다리지 않고 충돌을 검사했다면 통과했을 상태다.
        assertThat(fixture.requestCount("status = 'CONFIRMED'")).isZero()

        assertThat(accepted.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

        assertCode(late.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), CONFLICT, "둘째 수락")
        assertThat(fixture.requestRow(first.value)["status"]).isEqualTo("CONFIRMED")
        assertThat(fixture.requestRow(second.value)["status"]).isEqualTo("PENDING")
        assertThat(fixture.requestRow(second.value)["confirmed_start_at"]).isNull()
        assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
        // 겹치지 않는 다른 후보로는 확정할 수 있다.
        assertThat(service.accept(receiver, second, accept(MONDAY_20)).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `한 회원이 받은 신청과 보낸 신청이 서로 다른 응답자에게서 같은 시각으로 수락돼도 뒤 요청은 기다렸다가 409 로 끝난다`() {
        // 회원 2 는 1 → 2 신청의 응답자이고 2 → 4 신청의 신청자다. 두 신청을 수락하는 회원은 서로 다르다(2, 4).
        val received = request(1, 2)
        val sent = request(2, 4)

        val accepted = holdOpen { service.accept(MemberId(4), sent, accept(MONDAY_19)) }
        val late = pool.submit(Callable { runCatching { service.accept(receiver, received, accept(MONDAY_19)) } })
        assertWaitingForLock(late, "둘째 수락")
        // 작은 ID(1)는 이미 잠근 채로, 앞 트랜잭션이 쥔 회원 2 를 기다린다.
        assertThat(isMemberRowLocked(1)).isTrue()

        assertThat(accepted.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

        assertCode(late.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), CONFLICT, "둘째 수락")
        assertThat(fixture.requestRow(sent.value)["status"]).isEqualTo("CONFIRMED")
        assertThat(fixture.requestRow(received.value)["status"]).isEqualTo("PENDING")
        assertThat(notificationTypes()).containsExactlyInAnyOrder("2 REQUEST_CONFIRMED", "4 REQUEST_CONFIRMED")
    }

    @Test
    fun `수락이 커밋되기 전에 온 같은 시각의 새 신청은 회원 행에서 기다렸다가 방금 확정된 약속을 읽고 409 로 끝난다`() {
        val id = request(1, 2)

        val accepted = holdOpen { service.accept(receiver, id, accept(MONDAY_19)) }
        val late = pool.submit(Callable { runCatching { commandService.create(MemberId(3), body(receiverMemberId = 2)) } })
        assertWaitingForLock(late, "새 신청")
        // 확정이 아직 커밋되지 않아 밖에서는 약속이 없다. 잠그기 전에 읽었거나 옛 스냅샷을 썼다면 신청이 만들어졌을 상태다.
        assertThat(fixture.requestCount("status = 'CONFIRMED'")).isZero()

        assertThat(accepted.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

        assertCode(late.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), PROPOSED_TIME_CONFLICT, "새 신청")
        assertThat(fixture.requestCount("requester_member_id = 3")).isZero()
        assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
    }

    @Test
    fun `새 신청이 커밋되기 전에 온 같은 시각의 수락은 기다렸다가 확정되고 그 신청은 같은 시각으로 확정하지 못한다`() {
        val id = request(1, 2)

        val created = holdOpen { commandService.create(MemberId(3), body(receiverMemberId = 2)) }
        val late = pool.submit(Callable { runCatching { service.accept(receiver, id, accept(MONDAY_19)) } })
        assertWaitingForLock(late, "수락")

        val newId = CoffeeChatRequestId(created.commit().response.requestId)

        // 대기 중인 신청의 후보 일시는 약속이 아니므로 수락을 막지 않는다.
        assertThat(late.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertCode(runCatching { service.accept(receiver, newId, accept(MONDAY_19)) }.exceptionOrNull(), CONFLICT, "새 신청의 수락")
        assertThat(fixture.requestRow(newId.value)["status"]).isEqualTo("PENDING")
    }

    @Test
    fun `같은 회원이 낀 신청이라도 시작 시각이 다르면 뒤 요청은 기다렸다가 확정된다`() {
        val first = request(1, 2)
        val second = request(3, 2)

        val accepted = holdOpen { service.accept(receiver, first, accept(MONDAY_19)) }
        val late = pool.submit(Callable { runCatching { service.accept(receiver, second, accept(MONDAY_20)) } })
        assertWaitingForLock(late, "둘째 수락")

        accepted.commit()

        assertThat(late.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(fixture.requestCount("status = 'CONFIRMED'")).isEqualTo(2)
        assertThat(fixture.notificationCount()).isEqualTo(4)
    }

    @Test
    fun `한 회원이 받은 여러 신청을 같은 시각으로 동시에 수락해도 하나만 확정된다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            // 회원 2 ~ 7 이 회원 1 에게 보낸 신청 6건. 후보 일시가 모두 같다.
            val ids = (2L..7L).map { request(it, 1) }

            val results = runConcurrently(ids.size) { index -> service.accept(requester, ids[index], accept(MONDAY_19)) }

            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == DONE }).describedAs("round $round 확정 수: $outcomes").isEqualTo(1)
            assertThat(outcomes.filter { it != DONE }).describedAs("round $round").containsOnly(CONFLICT)
            assertThat(fixture.requestCount("status = 'CONFIRMED'")).describedAs("round $round 확정된 신청").isEqualTo(1)
            assertThat(fixture.requestCount("status = 'PENDING'")).isEqualTo(ids.size - 1)
            assertThat(fixture.notificationCount()).isEqualTo(2)
        }
    }

    @Test
    fun `세 회원이 서로 물린 신청 세 건을 같은 시각으로 동시에 수락해도 교착 없이 하나만 확정된다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            // 1 → 2, 2 → 3, 3 → 1. 어느 두 신청도 회원 한 명을 공유하고, 잠그는 회원 쌍이 모두 다르다.
            val ids = listOf(request(1, 2), request(2, 3), request(3, 1))
            val responders = listOf(2L, 3L, 1L).map(::MemberId)

            val results = runConcurrently(3) { index -> service.accept(responders[index], ids[index], accept(MONDAY_19)) }

            // 교착이 나면 한쪽이 DeadlockLoserDataAccessException 으로 실패해 outcomes 에서 바로 드러난다.
            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == DONE }).describedAs("round $round 확정 수: $outcomes").isEqualTo(1)
            assertThat(outcomes.filter { it != DONE }).describedAs("round $round").containsOnly(CONFLICT)
            assertThat(fixture.requestCount("status = 'CONFIRMED'")).describedAs("round $round 확정된 신청").isEqualTo(1)
        }
    }

    // ---------- 동시 열람 ----------

    @Test
    fun `열람 기록이 커밋되기 전에 온 두 번째 열람은 회원 행에서 기다렸다가 아무것도 하지 않고 끝난다`() {
        val id = request(1, 2)
        val firstAt = NOW.plusSeconds(10)
        clock.now = firstAt

        val first = holdOpen { service.recordFirstView(receiver, id) }
        // 두 번째 열람은 더 늦은 시각에 처리된다. 처음 열람 시각을 덮어쓰면 안 된다.
        clock.now = NOW.plusSeconds(500)
        val second = pool.submit(Callable { runCatching { service.recordFirstView(receiver, id) } })
        assertWaitingForLock(second, "둘째 열람")
        assertThat(fixture.requestRow(id.value)["first_viewed_at"]).isNull()

        first.commit()

        assertThat(second.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).isNull()
        assertThat(fixture.requestRow(id.value)["first_viewed_at"]).isEqualTo(fixture.utc(firstAt))
        assertThat(notificationTypes()).containsExactly("1 REQUEST_VIEWED")
        assertThat(fixture.count("select count(*) from inbox_notifications where occurred_at = ?", fixture.utc(firstAt))).isEqualTo(1)
    }

    @Test
    fun `받은 회원이 동시에 여러 번 열어도 열람 시각은 한 번만 남고 신청자 알림은 한 건이다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = request(1, 2)

            val results = runConcurrently(8) { service.recordFirstView(receiver, id) }

            results.forEachIndexed { index, result -> assertThat(result.exceptionOrNull()).describedAs("round $round 요청 $index").isNull() }
            assertThat(fixture.requestRow(id.value)["first_viewed_at"]).describedAs("round $round").isEqualTo(fixture.utc(NOW))
            assertThat(notificationTypes()).describedAs("round $round").containsExactly("1 REQUEST_VIEWED")
        }
    }

    @Test
    fun `수락이 커밋되기 전에 온 첫 열람은 기다렸다가 끝난 신청으로 보고 열람을 남기지 않는다`() {
        val id = request(1, 2)

        val accept = holdOpen { service.accept(receiver, id, accept()) }
        val view = pool.submit(Callable { runCatching { service.recordFirstView(receiver, id) } })
        assertWaitingForLock(view, "열람")

        accept.commit()

        assertThat(view.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).isNull()
        assertThat(fixture.requestRow(id.value)["first_viewed_at"]).isNull()
        assertThat(notificationTypes()).containsExactlyInAnyOrder("1 REQUEST_CONFIRMED", "2 REQUEST_CONFIRMED")
    }

    // ---------- 잠금 순서 ----------

    @Test
    fun `응답과 철회와 열람은 신청 방향과 무관하게 ID 가 작은 회원 행부터 잠근다`() {
        // 큰 ID(2)가 작은 ID(1)에게 보낸 신청. 응답자는 1, 신청자는 2 다.
        val actions =
            listOf<Pair<String, (CoffeeChatRequestId) -> Any>>(
                "수락" to { id -> service.accept(requester, id, accept()) },
                "거절" to { id -> service.reject(requester, id, reject("거절")) },
                "철회" to { id -> service.withdraw(receiver, id) },
                "열람" to { id -> service.recordFirstView(requester, id) },
            )
        actions.forEach { (description, action) ->
            clearRequests()
            val id = request(2, 1)

            // 1 을 다른 트랜잭션이 쥐고 있으면 2 를 잠그지 않은 채로 기다려야 한다.
            val lowerHeld = holdOpen { checkNotNull(memberProfiles.lockProfile(1)) }
            val waitingForLower = pool.submit(Callable { runCatching { action(id) } })
            assertWaitingForLock(waitingForLower, description)
            assertThat(isMemberRowLocked(2)).describedAs("$description: 작은 ID 를 기다리는 동안 큰 ID 는 잠그지 않는다").isFalse()
            lowerHeld.commit()
            assertThat(waitingForLower.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).describedAs(description).isNull()

            // 2 를 다른 트랜잭션이 쥐고 있으면 1 을 먼저 잠근 채로 2 를 기다린다.
            clearRequests()
            val again = request(2, 1)
            val higherHeld = holdOpen { checkNotNull(memberProfiles.lockProfile(2)) }
            val waitingForHigher = pool.submit(Callable { runCatching { action(again) } })
            assertWaitingForLock(waitingForHigher, description)
            assertThat(isMemberRowLocked(1)).describedAs("$description: 큰 ID 를 기다리는 동안 작은 ID 는 이미 잠겨 있다").isTrue()
            higherHeld.commit()
            assertThat(waitingForHigher.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).describedAs(description).isNull()
        }
    }

    // ---------- 수락과 회원 영구 삭제 ----------

    @Test
    fun `수락이 먼저 회원 행을 잠그면 영구 삭제는 기다렸다가 방금 확정된 신청까지 지운다`() {
        listOf(1L to "신청자", 2L to "받은 회원").forEach { (purged, description) ->
            clearRequests()
            val id = request(1, 2)

            val accept = holdOpen { service.accept(receiver, id, accept()) }
            val purge = pool.submit(Callable { runCatching { purgeService.purge(purged, PURGE_ACTOR) } })
            assertWaitingForLock(purge, "$description 영구 삭제")

            assertThat(accept.commit().status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)

            // 삭제는 잠금을 얻은 뒤에 신청을 찾으므로, 기다리는 동안 확정된 신청도 지운다. 외래키 오류로 실패하지 않는다.
            assertThat(purge.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).describedAs("$description 영구 삭제").isNull()
            assertNoTraceOf(purged)
            assertThat(fixture.requestCount()).describedAs("$description 삭제 뒤 신청").isZero()
            assertThat(fixture.roundCount()).isZero()
            // 남은 한 사람의 알림함에는 확정 알림이 남는다.
            assertThat(notificationTypes()).containsExactly("${3 - purged} REQUEST_CONFIRMED")
            // 다음 회차를 위해 지운 회원을 다시 만든다.
            fixture.deeper(purged)
        }
    }

    @Test
    fun `영구 삭제가 먼저 회원 행을 잠그면 수락 거절 철회 열람은 기다렸다가 없는 회원이나 없는 신청으로 끝나고 행을 남기지 않는다`() {
        val actions =
            listOf<Triple<String, Long, (CoffeeChatRequestId) -> Any>>(
                Triple("수락", 2L) { id -> service.accept(receiver, id, accept()) },
                Triple("거절", 2L) { id -> service.reject(receiver, id, reject("거절")) },
                Triple("철회", 1L) { id -> service.withdraw(requester, id) },
                Triple("열람", 2L) { id -> service.recordFirstView(receiver, id) },
            )
        listOf(1L, 2L).forEach { purged ->
            actions.forEach { (description, callerId, action) ->
                clearRequests()
                val id = request(1, 2)

                val purge = holdOpen { purgeService.purge(purged, PURGE_ACTOR) }
                val response = pool.submit(Callable { runCatching { action(id) } })
                assertWaitingForLock(response, "회원 $purged 삭제 중 $description")

                purge.commit()

                // 요청한 회원이 지워졌으면 없는 회원(신청 생성과 같은 코드), 상대가 지워졌으면 없는 신청이다.
                val expected = if (callerId == purged) MEMBER_GONE else NOT_FOUND
                assertCode(response.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), expected, "회원 $purged 삭제 뒤 $description")
                assertNoTraceOf(purged)
                assertThat(fixture.requestCount()).isZero()
                assertThat(fixture.roundCount()).isZero()
                assertThat(fixture.notificationCount()).isZero()
                fixture.deeper(purged)
            }
        }
    }

    // ---------- 응답과 회원 탈퇴 ----------

    @Test
    fun `탈퇴가 커밋되기 전에 온 그 회원의 열람 수락 거절 철회는 회원 행에서 기다렸다가 MEMBER-404-04 로 끝나고 아무것도 바꾸지 않는다`() {
        // 탈퇴는 회원 행을 남긴 채 탈퇴 상태로 바꾼다. 신청도 그대로 남으므로, 잠근 회원 행을 확인하지 않으면 탈퇴한 회원의 응답이 반영된다.
        val actions =
            listOf<Triple<String, Boolean, (MemberId, CoffeeChatRequestId) -> Any>>(
                Triple("열람", false) { caller, id -> service.recordFirstView(caller, id) },
                Triple("수락", false) { caller, id -> service.accept(caller, id, accept()) },
                Triple("거절", false) { caller, id -> service.reject(caller, id, reject("탈퇴한 회원의 거절")) },
                Triple("철회", true) { caller, id -> service.withdraw(caller, id) },
            )
        actions.forEachIndexed { index, (description, callerIsRequester, action) ->
            // 탈퇴하는 회원은 회차마다 새로 만든다. 상대(회원 1)보다 ID 가 커서 응답은 회원 1 을 먼저 잠근 채로 기다린다.
            val leaving = 300L + index
            fixture.deeper(leaving)
            clearRequests()
            val id = if (callerIsRequester) request(leaving, 1) else request(1, leaving)
            val before = fixture.requestRow(id.value)

            val withdrawal = holdOpen { fixture.markWithdrawn(leaving, NOW).let { true } }
            val response = pool.submit(Callable { runCatching { action(MemberId(leaving), id) } })
            assertWaitingForLock(response, "탈퇴 중 $description")
            assertThat(isMemberRowLocked(1)).describedAs("$description: 상대 회원 행은 이미 잠겨 있다").isTrue()

            withdrawal.commit()

            assertCode(response.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MEMBER_GONE, "탈퇴 뒤 $description")
            assertThat(fixture.requestRow(id.value)).describedAs("탈퇴 뒤 $description").isEqualTo(before)
            assertThat(fixture.notificationCount()).describedAs("탈퇴 뒤 $description 알림").isZero()
            // 회원 행과 신청은 남아 있다(영구 삭제와 다르다).
            assertThat(fixture.count("select count(*) from members where member_id = ? and status = 'WITHDRAWN'", leaving)).isEqualTo(1)
        }
    }

    @Test
    fun `응답이 먼저 회원 행을 잠그면 그 회원의 탈퇴는 기다렸다가 처리되고 응답은 그대로 반영된다`() {
        val leaving = 310L
        fixture.deeper(leaving)
        val id = request(1, leaving)

        val reject = holdOpen { service.reject(MemberId(leaving), id, reject("탈퇴 직전의 거절")) }
        val withdrawal = pool.submit(Callable { runCatching { readCommitted().executeWithoutResult { fixture.markWithdrawn(leaving, NOW) } } })
        assertWaitingForLock(withdrawal, "탈퇴")

        assertThat(reject.commit().status).isEqualTo(CoffeeChatRequestStatus.REJECTED)

        assertThat(withdrawal.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).isNull()
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("REJECTED")
        assertThat(notificationTypes()).containsExactly("1 REQUEST_REJECTED")
    }

    @Test
    fun `회원 영구 삭제와 그 회원이 낀 신청들의 응답이 동시에 와도 교착이나 외래키 오류 없이 끝나고 고아 행이 남지 않는다`() {
        var handledBeforeDelete = 0
        var notFoundAfterDelete = 0

        repeat(PURGE_ROUNDS) { round ->
            clearRequests()
            val id = 100L + round
            fixture.deeper(id)
            // 삭제되는 회원이 받은 신청 두 건(ID 가 더 작은 신청자), 보낸 신청 두 건.
            val received = listOf(request(1, id), request(2, id))
            val sent = listOf(request(id, 3), request(id, 4))

            val results =
                runConcurrently<Any>(6) { index ->
                    when (index) {
                        0 -> {
                            // 삭제가 늘 먼저 잠그지 않도록 회차마다 삭제의 출발을 0 ~ 6ms 늦춘다.
                            Thread.sleep((round % 4) * 2L)
                            purgeService.purge(id, PURGE_ACTOR)
                        }
                        1 -> service.accept(MemberId(id), received[0], accept(MONDAY_19))
                        2 -> service.reject(MemberId(id), received[1], reject("거절"))
                        3 -> service.accept(MemberId(3), sent[0], accept(MONDAY_20))
                        4 -> service.withdraw(MemberId(id), sent[1])
                        else -> service.recordFirstView(MemberId(id), received[1])
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("round $round 영구 삭제").isNull()
            // 응답은 삭제보다 먼저 잠갔으면 처리되고, 삭제 뒤에 잠갔으면 없는 신청이나 자격 없음으로 끝난다. 그 밖의 실패는 없어야 한다.
            results.drop(1).forEachIndexed { index, result ->
                val failure = result.exceptionOrNull()
                if (failure == null) {
                    handledBeforeDelete++
                } else {
                    assertThat(failure).describedAs("round $round 요청 ${index + 1}").isInstanceOf(BusinessException::class.java)
                    assertThat((failure as BusinessException).getCode().getCode())
                        .describedAs("round $round 요청 ${index + 1}")
                        .isIn(NOT_FOUND, MEMBER_GONE)
                    notFoundAfterDelete++
                }
            }
            assertNoTraceOf(id)
            // 삭제된 회원이 낀 신청은 먼저 처리됐더라도 모두 지워졌다.
            assertThat(fixture.requestCount()).describedAs("round $round 남은 신청").isZero()
            assertThat(fixture.roundCount()).isZero()
        }

        println(
            "[coffee-chat-response] 영구 삭제 대 응답 ${PURGE_ROUNDS}회(회당 응답 5건): " +
                "삭제 전 처리 $handledBeforeDelete, 삭제 후 없음 $notFoundAfterDelete",
        )
        assertThat(handledBeforeDelete + notFoundAfterDelete).isEqualTo(PURGE_ROUNDS * 5)
        // 다른 회원의 행은 건드리지 않는다.
        assertThat(fixture.count("select count(*) from members where member_id between 1 and $MEMBER_COUNT")).isEqualTo(MEMBER_COUNT.toInt())
    }

    /** 응답을 기다리는 신청 한 건을 직접 넣는다. 후보 일시는 2027-01-04(월) 19:00, 20:00 KST 다. */
    private fun request(
        requesterId: Long,
        receiverId: Long,
    ): CoffeeChatRequestId = CoffeeChatRequestId(fixture.request(requesterId = requesterId, receiverId = receiverId, requestedAt = NOW.minusSeconds(60)))

    private fun accept(selectedProposedAt: String = MONDAY_19) = CoffeeChatRequestAcceptRequest(selectedProposedAt)

    private fun reject(detail: String) = CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.CUSTOM, detail)

    /** 알림마다 "수신자 유형". */
    private fun notificationTypes(): List<String> =
        jdbc.queryForList(
            "select concat(recipient_member_id, ' ', type) from inbox_notifications order by recipient_member_id, type",
            String::class.java,
        )

    /** 영구 삭제된 회원의 회원 행과 신청·알림이 없고, 어느 테이블에도 부모 없는 행이 없다. */
    private fun assertNoTraceOf(memberId: Long) {
        assertThat(fixture.count("select count(*) from members where member_id = ?", memberId)).describedAs("회원 $memberId").isZero()
        assertThat(fixture.requestCount("requester_member_id = $memberId or receiver_member_id = $memberId"))
            .describedAs("회원 $memberId 의 신청")
            .isZero()
        assertThat(fixture.notificationCount("recipient_member_id = $memberId")).describedAs("회원 $memberId 의 알림").isZero()
        assertThat(fixture.orphanRows()).describedAs("고아 행").isZero()
    }

    private fun clearRequests() {
        jdbc.execute("delete from coffee_chat_request_rounds")
        jdbc.execute("delete from coffee_chat_requests")
        jdbc.execute("delete from inbox_notifications")
    }

    /** 요청마다 "DONE" 또는 업무 오류 코드. 업무 오류가 아닌 실패(교착, 잠금 대기 초과, 무결성 오류)는 바로 테스트 실패다. */
    private fun outcomes(
        results: List<Result<Any>>,
        description: String,
    ): List<String> =
        results.mapIndexed { index, result ->
            val failure = result.exceptionOrNull()
            if (failure == null) {
                DONE
            } else {
                assertThat(failure).describedAs("$description 요청 $index").isInstanceOf(BusinessException::class.java)
                (failure as BusinessException).getCode().getCode()
            }
        }

    private fun assertCode(
        failure: Throwable?,
        expected: String,
        description: String,
    ) {
        assertThat(failure).describedAs(description).isInstanceOf(BusinessException::class.java)
        assertThat((failure as BusinessException).getCode().getCode()).describedAs(description).isEqualTo(expected)
    }

    /**
     * 다른 연결에서 [memberId] 회원 행을 기다리지 않고 잠가 본다. 이미 잠겨 있으면 true.
     * 자동 커밋이라 잠금을 얻더라도 문이 끝나면 바로 풀린다.
     */
    private fun isMemberRowLocked(memberId: Long): Boolean =
        try {
            jdbc.queryForList("select member_id from members where member_id = ? for update nowait", Long::class.java, memberId)
            false
        } catch (e: DataAccessException) {
            val errorCode = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<SQLException>().firstOrNull()?.errorCode
            if (errorCode != ER_LOCK_NOWAIT) throw e
            true
        }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    /**
     * [action] 을 READ_COMMITTED 트랜잭션 안에서 실행한 뒤 커밋하지 않고 멈춰 둔다.
     * 서비스 메서드는 이 바깥 트랜잭션에 참여하므로, 서비스가 잡은 회원 행 잠금이 [HeldTransaction.commit] 까지 유지된다.
     */
    private fun <T : Any> holdOpen(action: () -> T): HeldTransaction<T> {
        val acted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val future =
            pool.submit(
                Callable {
                    readCommitted().execute {
                        val value =
                            try {
                                action()
                            } finally {
                                acted.countDown()
                            }
                        check(release.await(WAIT_SECONDS, TimeUnit.SECONDS)) { "앞 트랜잭션을 끝내라는 신호가 오지 않았습니다" }
                        value
                    }!!
                },
            )
        check(acted.await(WAIT_SECONDS, TimeUnit.SECONDS)) { "앞 트랜잭션이 시작되지 않았습니다" }
        // action 이 실패했다면 여기서 바로 드러낸다.
        if (future.isDone) future.get()
        return HeldTransaction(future, release)
    }

    private class HeldTransaction<T>(
        private val future: Future<T>,
        private val release: CountDownLatch,
    ) {
        fun commit(): T {
            release.countDown()
            return future.get(WAIT_SECONDS, TimeUnit.SECONDS)
        }
    }

    /**
     * 요청이 끝나지 않았고 이 스키마의 members 행 잠금을 기다리고 있음을 확인한다.
     * 시간만 재면 단순히 느린 요청과 구분되지 않으므로 InnoDB 가 보고하는 잠금 대기를 직접 본다.
     */
    private fun assertWaitingForLock(
        request: Future<*>,
        description: String,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (memberRowLockWaiters() < 1 && !request.isDone && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        assertThat(request.isDone).describedAs("$description 요청은 앞 트랜잭션이 끝날 때까지 끝나면 안 된다").isFalse()
        assertThat(memberRowLockWaiters()).describedAs("$description 요청이 회원 행 잠금 대기 중").isGreaterThanOrEqualTo(1)
        // 잠금 대기에 들어간 뒤에도 잠시 그대로인지 한 번 더 본다.
        Thread.sleep(LOCK_HOLD_PROOF_MILLIS)
        assertThat(request.isDone).describedAs("$description 요청은 잠금이 풀리기 전에 끝나면 안 된다").isFalse()
    }

    /** 이 스키마의 members 테이블 잠금을 기다리는 요청 수. */
    private fun memberRowLockWaiters(): Int =
        fixture.count(
            "select count(*) from performance_schema.data_lock_waits w " +
                "join performance_schema.data_locks l on l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID " +
                "where l.OBJECT_SCHEMA = database() and l.OBJECT_NAME = 'members'",
        )

    private fun <T> runConcurrently(
        count: Int,
        task: (Int) -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val futures =
            (0 until count).map { index ->
                pool.submit(
                    Callable {
                        ready.countDown()
                        start.await()
                        runCatching { task(index) }
                    },
                )
            }
        ready.await()
        start.countDown()
        // 교착이나 잠금 대기로 멈추면 여기서 TimeoutException 으로 테스트가 실패한다.
        return futures.map { it.get(60, TimeUnit.SECONDS) }
    }

    companion object {
        /** 2026-12-29(화) 12:00 KST. 다음 월요일(2027-01-04) 19:00, 20:00 이 기본 후보 일시다. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val MEMBER_COUNT = 9L
        private const val RACE_ROUNDS = 20
        private const val PURGE_ROUNDS = 20
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        /** MySQL: NOWAIT 로 잠그려는 행이 이미 잠겨 있다. */
        private const val ER_LOCK_NOWAIT = 3572

        private const val DONE = "DONE"
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val MEMBER_GONE = "MEMBER-404-04"
        private const val PROCESSED = "COFFEE_CHAT_REQUEST-409-08"
        private const val CONFLICT = "COFFEE_CHAT_REQUEST-409-12"
        private const val PROPOSED_TIME_CONFLICT = "COFFEE_CHAT_REQUEST-409-16"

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
