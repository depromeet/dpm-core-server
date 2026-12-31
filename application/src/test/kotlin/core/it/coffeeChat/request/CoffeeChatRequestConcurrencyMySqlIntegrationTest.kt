package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCreateResult
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.support.CoffeeChatRequestTestFixture.Companion.REQUEST_KEY
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.MutableClock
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
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.DayOfWeek
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 실제 MySQL(배포 DDL)에서 회원 행 잠금이 동시 신청·상대의 설정 변경·회원 영구 삭제를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 요청이 InnoDB 잠금 대기에 들어간 것을 확인하고,
 *   앞 트랜잭션을 끝낸 뒤 두 번째 요청의 결과와 최종 상태를 본다. 순차 실행으로는 통과할 수 없다.
 * - 반복 경합 테스트: 여러 스레드가 동시에 신청해도 대기 3건 한도·같은 상대 한 건·요청 키 한 건이 지켜지는지 본다.
 *   업무 규칙으로 거절된 신청 외의 실패(교착, 잠금 대기 초과, 유니크·외래키 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatRequestConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatRequestCommandService

    @Autowired lateinit var settingCommands: CoffeeChatSettingCommandService

    @Autowired lateinit var settingQueries: CoffeeChatSettingQueryService

    @Autowired lateinit var businessCardCommands: BusinessCardCommandService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var memberProfiles: MemberProfilePersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture
    private lateinit var pool: ExecutorService

    private val requester = MemberId(1)
    private val target = MemberId(2)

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

    @Test
    fun `같은 신청자가 여러 상대에게 동시에 신청해도 응답을 기다리는 신청은 3건을 넘지 않는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()

            // 상대 8명에게 동시에 한 건씩
            val results = runConcurrently(8) { index -> service.create(requester, body(receiverMemberId = index + 2L)) }

            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == CREATED }).describedAs("round $round 성공 수").isEqualTo(3)
            assertThat(outcomes.filter { it != CREATED }).describedAs("round $round 거절 사유").containsOnly(LIMIT_REACHED)
            assertThat(fixture.sentPendingCount(1)).describedAs("round $round 대기 수").isEqualTo(3)
            assertThat(fixture.roundCount()).isEqualTo(3)
            assertThat(fixture.notificationCount()).isEqualTo(6)
        }
    }

    @Test
    fun `대기 2건이 있을 때 동시에 보낸 신청은 한 건만 받아들여진다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            (2L..3L).forEach { fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minusSeconds(60)) }

            val results = runConcurrently(5) { index -> service.create(requester, body(receiverMemberId = index + 4L)) }

            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == CREATED }).describedAs("round $round 성공 수").isEqualTo(1)
            assertThat(outcomes.filter { it != CREATED }).containsOnly(LIMIT_REACHED)
            assertThat(fixture.sentPendingCount(1)).describedAs("round $round 대기 수").isEqualTo(3)
        }
    }

    @Test
    fun `같은 상대에게 동시에 보낸 신청은 한 건만 만들어진다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()

            // 요청 키가 없거나 서로 다른, 내용이 다른 신청 6건
            val results =
                runConcurrently(6) { index ->
                    service.create(
                        requester,
                        body(story = "이야기 $index", requestKey = if (index % 2 == 0) null else requestKey(index)),
                    )
                }

            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == CREATED }).describedAs("round $round 성공 수").isEqualTo(1)
            assertThat(outcomes.filter { it != CREATED }).describedAs("round $round 거절 사유").containsOnly(ALREADY_PENDING)
            assertThat(fixture.requestCount("requester_member_id = 1 and receiver_member_id = 2")).isEqualTo(1)
            assertThat(fixture.roundCount()).isEqualTo(1)
            assertThat(fixture.notificationCount()).isEqualTo(2)
        }
    }

    @Test
    fun `같은 요청 키의 동시 재전송은 한 건만 만들고 모두 같은 신청을 돌려받는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()

            val results = runConcurrently(6) { service.create(requester, body(requestKey = REQUEST_KEY)) }

            results.forEachIndexed { index, result ->
                assertThat(result.exceptionOrNull()).describedAs("round $round 요청 $index").isNull()
            }
            val created = results.map { it.getOrThrow() }
            assertThat(created.count { it.created }).describedAs("round $round 새로 만든 수").isEqualTo(1)
            assertThat(created.map { it.response }.distinct()).describedAs("round $round 응답").hasSize(1)
            assertThat(fixture.requestCount()).describedAs("round $round 신청 수").isEqualTo(1)
            assertThat(fixture.roundCount()).isEqualTo(1)
            assertThat(fixture.notificationCount()).isEqualTo(2)
        }
    }

    @Test
    fun `같은 요청 키로 내용이 다른 신청이 동시에 와도 먼저 처리된 한 건만 남고 나머지는 409 다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()

            // 같은 키로 상대가 서로 다른 신청 4건. 대기 한도(3건)보다 요청 키 판정이 먼저다.
            val results = runConcurrently(4) { index -> service.create(requester, body(receiverMemberId = index + 2L, requestKey = REQUEST_KEY)) }

            val outcomes = outcomes(results, "round $round")
            assertThat(outcomes.count { it == CREATED }).describedAs("round $round 성공 수").isEqualTo(1)
            assertThat(outcomes.filter { it != CREATED }).describedAs("round $round 거절 사유").containsOnly(KEY_REUSED)
            assertThat(fixture.requestCount()).isEqualTo(1)
        }
    }

    @Test
    fun `서로에게 동시에 신청해도 교착 없이 둘 다 만들어진다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()

            // 1 ↔ 2, 2 ↔ 3, 1 ↔ 3 을 양방향으로 동시에. 회원마다 보낸 신청은 2건이라 한도에 걸리지 않는다.
            val pairs = listOf(1L to 2L, 2L to 1L, 2L to 3L, 3L to 2L, 1L to 3L, 3L to 1L)
            val results =
                runConcurrently(pairs.size) { index ->
                    val (from, to) = pairs[index]
                    service.create(MemberId(from), body(receiverMemberId = to))
                }

            // 교착이 나면 한쪽이 DeadlockLoserDataAccessException 으로 실패한다.
            assertThat(outcomes(results, "round $round")).describedAs("round $round").containsOnly(CREATED)
            assertThat(fixture.requestCount()).isEqualTo(6)
            assertThat(fixture.notificationCount()).isEqualTo(12)
        }
    }

    @Test
    fun `회원 행은 신청 방향과 무관하게 ID 가 작은 쪽부터 잠근다`() {
        // 큰 ID(2)가 작은 ID(1)에게 신청한다. 1 을 다른 트랜잭션이 쥐고 있으면 2 를 잠그지 않은 채로 기다려야 한다.
        val lowerHeld = holdOpen { checkNotNull(memberProfiles.lockProfile(1)) }
        val fromHigher = pool.submit(Callable { runCatching { service.create(target, body(receiverMemberId = 1)) } })
        assertWaitingForLock(fromHigher, "2 → 1 신청")
        assertThat(isMemberRowLocked(2)).describedAs("작은 ID 를 기다리는 동안 큰 ID 는 잠그지 않는다").isFalse()
        lowerHeld.commit()
        assertThat(fromHigher.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().created).isTrue()

        // 반대로 2 를 다른 트랜잭션이 쥐고 있으면, 어느 방향의 신청이든 1 을 먼저 잠근 채로 2 를 기다린다.
        clearRequests()
        val higherHeld = holdOpen { checkNotNull(memberProfiles.lockProfile(2)) }
        val again = pool.submit(Callable { runCatching { service.create(target, body(receiverMemberId = 1)) } })
        assertWaitingForLock(again, "2 → 1 신청")
        assertThat(isMemberRowLocked(1)).describedAs("큰 ID 를 기다리는 동안 작은 ID 는 이미 잠겨 있다").isTrue()
        higherHeld.commit()
        assertThat(again.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().created).isTrue()
    }

    @Test
    fun `대기 2건에서 셋째 신청이 커밋되기 전에 온 넷째 신청은 회원 행에서 기다렸다가 다시 읽어 409 로 거절된다`() {
        (2L..3L).forEach { fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minusSeconds(60)) }

        // 셋째 대기 신청을 만들고 커밋하지 않은 채 멈춘다. 신청자 회원 행 잠금을 쥐고 있다.
        val third = holdOpen { service.create(requester, body(receiverMemberId = 4)) }
        val fourth = pool.submit(Callable { runCatching { service.create(requester, body(receiverMemberId = 5)) } })
        assertWaitingForLock(fourth, "넷째 신청")
        // 셋째가 아직 커밋되지 않아 밖에서는 대기 2건으로 보인다. 넷째가 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.sentPendingCount(1)).isEqualTo(2)

        assertThat(third.commit().created).isTrue()

        // 넷째는 잠금을 얻은 뒤에 셋째가 커밋한 신청까지 읽어 한도로 거절됐다.
        assertCode(fourth.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), LIMIT_REACHED, "넷째 신청")
        assertThat(fixture.sentPendingCount(1)).isEqualTo(3)
        assertThat(fixture.requestCount("receiver_member_id = 5")).isZero()
        assertThat(fixture.roundCount()).isEqualTo(3)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `같은 상대에게 보낸 첫 신청이 커밋되기 전에 온 둘째 신청은 회원 행에서 기다렸다가 다시 읽어 409 로 거절된다`() {
        val first = holdOpen { service.create(requester, body()) }
        val second = pool.submit(Callable { runCatching { service.create(requester, body(story = "다른 이야기")) } })
        assertWaitingForLock(second, "둘째 신청")
        // 첫 신청이 아직 커밋되지 않아 밖에서는 신청이 없는 것으로 보인다.
        assertThat(fixture.requestCount()).isZero()

        assertThat(first.commit().created).isTrue()

        assertCode(second.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), ALREADY_PENDING, "둘째 신청")
        assertThat(fixture.requestCount("requester_member_id = 1 and receiver_member_id = 2")).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `상대가 먼저 닫으면 신청은 기다렸다가 409 로 거절되고 아무것도 남기지 않는다`() {
        val close = holdOpen { settingCommands.changeOpen(target, false) }
        val request = pool.submit(Callable { runCatching { service.create(requester, body()) } })
        assertWaitingForLock(request, "신청")
        // 닫기가 아직 커밋되지 않았으므로 밖에서는 열려 있는 것으로 보인다.
        assertThat(settingQueries.isOpen(target)).isTrue()

        close.commit()

        // 신청은 잠금 전의 "열림"이 아니라 닫기가 커밋한 "닫힘"을 읽고 거절됐다.
        assertCode(request.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), TARGET_CLOSED, "신청")
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    @Test
    fun `신청이 먼저 상대 회원 행을 잠그면 닫기는 기다렸다가 닫고 이미 만든 신청은 남는다`() {
        val request = holdOpen { service.create(requester, body()) }
        val close = pool.submit(Callable { runCatching { settingCommands.changeOpen(target, false) } })
        assertWaitingForLock(close, "닫기")
        // 신청이 아직 커밋되지 않았으므로 밖에서는 보이지 않는다.
        assertThat(fixture.requestCount()).isZero()

        assertThat(request.commit().created).isTrue()

        assertThat(close.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().isOpen).isFalse()
        assertThat(settingQueries.isOpen(target)).isFalse()
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `상대가 가능한 시간을 먼저 바꾸면 신청은 기다렸다가 바뀐 시간으로 판단한다`() {
        // 월요일 저녁만 열어 둔 상대가 화요일 저녁으로 바꾼다. 신청은 월요일 저녁 두 일시다.
        val change = holdOpen { settingCommands.replaceAvailableTimes(target, listOf(TUESDAY_EVENING), isOpen = null) }
        val request = pool.submit(Callable { runCatching { service.create(requester, body()) } })
        assertWaitingForLock(request, "신청")

        change.commit()

        assertCode(request.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), OUT_OF_AVAILABLE_TIME, "신청")
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    @Test
    fun `상대의 닫기와 신청이 동시에 와도 닫힌 뒤에 만들어진 신청은 없다`() {
        var requestedFirst = 0
        var closedFirst = 0

        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            settingCommands.changeOpen(target, true)

            val results =
                runConcurrently<Any>(2) { index ->
                    if (index == 0) settingCommands.changeOpen(target, false) else service.create(requester, body())
                }

            assertThat(results[0].exceptionOrNull()).describedAs("round $round 닫기").isNull()
            assertThat(settingQueries.isOpen(target)).describedAs("round $round 최종 닫힘").isFalse()
            val failure = results[1].exceptionOrNull()
            if (failure == null) {
                // 신청이 먼저 회원 행을 잠갔다.
                assertThat(fixture.requestCount()).describedAs("round $round 신청 수").isEqualTo(1)
                assertThat(fixture.notificationCount()).isEqualTo(2)
                requestedFirst++
            } else {
                assertCode(failure, TARGET_CLOSED, "round $round 신청")
                assertThat(fixture.requestCount()).describedAs("round $round 신청 수").isZero()
                assertThat(fixture.notificationCount()).isZero()
                closedFirst++
            }
        }

        println("[coffee-chat-request] 닫기 대 신청 ${RACE_ROUNDS}회: 신청 먼저 $requestedFirst, 닫기 먼저 $closedFirst")
        assertThat(requestedFirst + closedFirst).isEqualTo(RACE_ROUNDS)
    }

    @Test
    fun `상대가 먼저 명함을 비공개로 바꾸면 신청은 기다렸다가 404-01 로 거절되고 아무것도 남기지 않는다`() {
        val hide = holdOpen { businessCardCommands.changeMyVisibility(target, false) }
        val request = pool.submit(Callable { runCatching { service.create(requester, body()) } })
        assertWaitingForLock(request, "신청")
        // 비공개 전환이 아직 커밋되지 않았으므로 밖에서는 열려 있는 것으로 보인다.
        assertThat(settingQueries.isOpen(target)).isTrue()

        hide.commit()

        assertCode(request.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), TARGET_NOT_ELIGIBLE, "신청")
        assertThat(settingQueries.isOpen(target)).isFalse()
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()

        // 다시 공개해도 커피챗은 닫힌 채라 신청할 수 없고, 직접 열어야 신청할 수 있다.
        businessCardCommands.changeMyVisibility(target, true)
        assertCode(runCatching { service.create(requester, body()) }.exceptionOrNull(), TARGET_CLOSED, "다시 공개한 뒤 신청")
        settingCommands.changeOpen(target, true)
        assertThat(service.create(requester, body()).created).isTrue()
    }

    @Test
    fun `신청이 먼저 상대 회원 행을 잠그면 비공개 전환은 기다렸다가 커피챗을 닫고 이미 만든 신청은 남는다`() {
        val request = holdOpen { service.create(requester, body()) }
        val hide = pool.submit(Callable { runCatching { businessCardCommands.changeMyVisibility(target, false) } })
        assertWaitingForLock(hide, "비공개 전환")
        assertThat(fixture.requestCount()).isZero()

        assertThat(request.commit().created).isTrue()

        assertThat(hide.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().isPublic).isFalse()
        assertThat(settingQueries.isOpen(target)).isFalse()
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `상대의 비공개 전환과 신청이 동시에 와도 비공개로 바뀐 뒤에 만들어진 신청은 없다`() {
        var requestedFirst = 0
        var hiddenFirst = 0

        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            businessCardCommands.changeMyVisibility(target, true)
            settingCommands.changeOpen(target, true)

            val results =
                runConcurrently<Any>(2) { index ->
                    if (index == 0) businessCardCommands.changeMyVisibility(target, false) else service.create(requester, body())
                }

            assertThat(results[0].exceptionOrNull()).describedAs("round $round 비공개 전환").isNull()
            assertThat(settingQueries.isOpen(target)).describedAs("round $round 최종 닫힘").isFalse()
            val failure = results[1].exceptionOrNull()
            if (failure == null) {
                // 신청이 먼저 회원 행을 잠갔다.
                assertThat(fixture.requestCount()).describedAs("round $round 신청 수").isEqualTo(1)
                assertThat(fixture.notificationCount()).isEqualTo(2)
                requestedFirst++
            } else {
                assertCode(failure, TARGET_NOT_ELIGIBLE, "round $round 신청")
                assertThat(fixture.requestCount()).describedAs("round $round 신청 수").isZero()
                assertThat(fixture.notificationCount()).isZero()
                hiddenFirst++
            }
        }

        println("[coffee-chat-request] 비공개 전환 대 신청 ${RACE_ROUNDS}회: 신청 먼저 $requestedFirst, 비공개 먼저 $hiddenFirst")
        assertThat(requestedFirst + hiddenFirst).isEqualTo(RACE_ROUNDS)
    }

    @Test
    fun `상대의 영구 삭제가 먼저 회원 행을 잠그면 신청은 기다렸다가 404 로 끝나고 행을 남기지 않는다`() {
        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val request = pool.submit(Callable { runCatching { service.create(requester, body()) } })
        assertWaitingForLock(request, "신청")

        purge.commit()

        assertCode(request.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), TARGET_NOT_ELIGIBLE, "신청")
        assertNoTraceOf(2)
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    @Test
    fun `신청자의 영구 삭제가 먼저 회원 행을 잠그면 신청은 기다렸다가 MEMBER-404-04 로 끝난다`() {
        val purge = holdOpen { purgeService.purge(1, PURGE_ACTOR) }
        val request = pool.submit(Callable { runCatching { service.create(requester, body()) } })
        assertWaitingForLock(request, "신청")

        purge.commit()

        assertCode(request.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MEMBER_NOT_FOUND, "신청")
        assertNoTraceOf(1)
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    @Test
    fun `신청이 먼저 회원 행을 잠그면 영구 삭제는 기다렸다가 방금 만든 신청까지 지운다`() {
        listOf(1L to "보낸 사람", 2L to "받은 사람").forEach { (purged, description) ->
            clearRequests()
            val request = holdOpen { service.create(requester, body()) }
            val purge = pool.submit(Callable { runCatching { purgeService.purge(purged, PURGE_ACTOR) } })
            assertWaitingForLock(purge, "$description 영구 삭제")

            assertThat(request.commit().created).isTrue()

            // 삭제는 잠금을 얻은 뒤에 신청을 찾으므로, 기다리는 동안 커밋된 신청도 지운다. 외래키 오류로 실패하지 않는다.
            assertThat(purge.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).describedAs("$description 영구 삭제").isNull()
            assertNoTraceOf(purged)
            assertThat(fixture.requestCount()).describedAs("$description 삭제 뒤 신청").isZero()
            assertThat(fixture.roundCount()).isZero()
            // 남은 한 사람의 알림함에는 알림이 남는다.
            assertThat(fixture.notificationCount()).isEqualTo(1)
            // 다음 회차를 위해 지운 회원을 다시 만든다.
            fixture.deeper(purged)
        }
    }

    @Test
    fun `회원 영구 삭제와 그 회원이 낀 신청들이 동시에 와도 교착이나 외래키 오류 없이 끝나고 고아 행이 남지 않는다`() {
        var createdBeforeDelete = 0
        var rejectedAfterDelete = 0

        repeat(PURGE_ROUNDS) { round ->
            clearRequests()
            val id = 100L + round
            fixture.deeper(id)

            val results =
                runConcurrently<Any>(4) { index ->
                    when (index) {
                        0 -> purgeService.purge(id, PURGE_ACTOR)
                        // 삭제되는 회원이 받는 신청 두 건(ID 가 더 작은 신청자), 보내는 신청 한 건
                        1 -> service.create(MemberId(1), body(receiverMemberId = id))
                        2 -> service.create(MemberId(2), body(receiverMemberId = id))
                        else -> service.create(MemberId(id), body(receiverMemberId = 3))
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("round $round 영구 삭제").isNull()
            // 신청은 삭제보다 먼저 잠갔으면 성공하고, 삭제 뒤에 잠갔으면 대상 없음으로 끝난다. 그 밖의 실패는 없어야 한다.
            results.drop(1).forEachIndexed { index, result ->
                val failure = result.exceptionOrNull()
                if (failure == null) {
                    createdBeforeDelete++
                } else {
                    assertCode(failure, if (index == 2) MEMBER_NOT_FOUND else TARGET_NOT_ELIGIBLE, "round $round 요청 ${index + 1}")
                    rejectedAfterDelete++
                }
            }
            assertNoTraceOf(id)
            // 삭제된 회원이 낀 신청은 먼저 만들어졌더라도 모두 지워졌다.
            assertThat(fixture.requestCount()).describedAs("round $round 남은 신청").isZero()
            assertThat(fixture.roundCount()).isZero()
        }

        println(
            "[coffee-chat-request] 영구 삭제 대 신청 ${PURGE_ROUNDS}회(회당 신청 3건): " +
                "삭제 전 생성 $createdBeforeDelete, 삭제 후 거절 $rejectedAfterDelete",
        )
        assertThat(createdBeforeDelete + rejectedAfterDelete).isEqualTo(PURGE_ROUNDS * 3)
        // 다른 회원의 행은 건드리지 않는다.
        assertThat(fixture.count("select count(*) from members where member_id between 1 and $MEMBER_COUNT")).isEqualTo(MEMBER_COUNT.toInt())
    }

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

    /** 요청마다 "CREATED" 또는 업무 오류 코드. 업무 오류가 아닌 실패(교착, 잠금 대기 초과, 무결성 오류)는 바로 테스트 실패다. */
    private fun outcomes(
        results: List<Result<CoffeeChatRequestCreateResult>>,
        description: String,
    ): List<String> =
        results.mapIndexed { index, result ->
            val failure = result.exceptionOrNull()
            if (failure == null) {
                assertThat(result.getOrThrow().created).describedAs("$description 요청 $index").isTrue()
                CREATED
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

    private fun requestKey(index: Int): String = "00000000-0000-4000-8000-%012d".format(index)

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
        private const val RACE_ROUNDS = 30
        private const val PURGE_ROUNDS = 20
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        /** MySQL: NOWAIT 로 잠그려는 행이 이미 잠겨 있다. */
        private const val ER_LOCK_NOWAIT = 3572

        private const val CREATED = "CREATED"
        private const val MEMBER_NOT_FOUND = "MEMBER-404-04"
        private const val TARGET_NOT_ELIGIBLE = "COFFEE_CHAT_REQUEST-404-01"
        private const val TARGET_CLOSED = "COFFEE_CHAT_REQUEST-409-01"
        private const val LIMIT_REACHED = "COFFEE_CHAT_REQUEST-409-02"
        private const val ALREADY_PENDING = "COFFEE_CHAT_REQUEST-409-03"
        private const val OUT_OF_AVAILABLE_TIME = "COFFEE_CHAT_REQUEST-409-05"
        private const val KEY_REUSED = "COFFEE_CHAT_REQUEST-409-06"

        private val TUESDAY_EVENING =
            CoffeeChatAvailableTimeRequest(daysOfWeek = listOf(DayOfWeek.TUESDAY), startTime = "19:00", endTime = "21:00", memo = null)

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
