package core.it.coffeeChat.talkMenu

import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.MutableClock
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.talkMenu.CoffeeChatTalkMenuMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 실제 MySQL(배포 DDL)에서 두 당사자의 회원 행 잠금이 같은 약속의 선택·해제와 회원 영구 삭제를 순서대로 세우는지,
 * 기수 잠금이 동시에 온 세트 교체를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 요청이 InnoDB 잠금 대기에 들어간 것을 확인하고,
 *   앞 트랜잭션을 끝낸 뒤 두 번째 요청의 결과와 최종 상태를 본다. 순차 실행으로는 통과할 수 없다.
 *   두 번째 요청은 서비스가 선언한 격리 수준으로 실행되므로, 잠금을 기다린 뒤에 앞 트랜잭션의 커밋을 실제로 읽는지도 함께 드러난다.
 * - 반복 경합 테스트: 여러 스레드가 동시에 요청해도 (약속, 참여자, 메뉴)의 기록이 한 건을 넘지 않고, 지워진 신청을 가리키는
 *   기록이 남지 않으며, 한 기수에 세트가 하나만 온전히 올라가는지 본다.
 *   업무 규칙으로 거절된 요청 외의 실패(교착, 잠금 대기 초과, 유니크·외래키 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatTalkMenuMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatTalkMenuConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var selectionService: CoffeeChatTalkMenuSelectionService

    @Autowired lateinit var queryService: CoffeeChatTalkMenuQueryService

    @Autowired lateinit var commandService: CoffeeChatTalkMenuCommandService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatTalkMenuMySqlFixture
    private lateinit var pool: ExecutorService
    private lateinit var menus: List<Long>
    private var requestId = 0L

    private val requester = MemberId(1)
    private val receiver = MemberId(2)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatTalkMenuMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..4L).forEach { fixture.deeper(it) }
        fixture.organizer(ORGANIZER_A)
        fixture.organizer(ORGANIZER_B)
        menus = fixture.menuSet()
        requestId = fixture.appointment(1, 2)
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    // ---------- 같은 약속의 선택 대 해제 ----------

    @Test
    fun `선택이 커밋되기 전에 온 해제는 회원 행에서 기다렸다가 그 선택을 보고 지운다`() {
        val select = holdOpen { select(requester, menus[0]) }
        val deselect = pool.submit(Callable { runCatching { select(requester, menus[0], selected = false) } })
        assertWaitingForLock(deselect, "해제")
        // 선택이 아직 커밋되지 않아 밖에서는 기록이 없다.
        assertThat(fixture.selectionCount()).isZero()

        assertThat(select.commit().selectedCount).isEqualTo(1)

        val result = deselect.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(result.selectedCount).isZero()
        assertThat(fixture.selectionCount()).isZero()
    }

    @Test
    fun `해제가 커밋되기 전에 온 선택은 회원 행에서 기다렸다가 다시 기록을 남긴다`() {
        select(requester, menus[0])

        val deselect = holdOpen { select(requester, menus[0], selected = false) }
        val reselect = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(reselect, "선택")
        assertThat(fixture.selectionCount()).isEqualTo(1)

        assertThat(deselect.commit().selectedCount).isZero()

        assertThat(reselect.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
    }

    @Test
    fun `상대의 선택이 커밋되기 전에 온 내 선택도 같은 약속이면 기다렸다가 각자 한 건씩 남긴다`() {
        val theirs = holdOpen { select(receiver, menus[0]) }
        val mine = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(mine, "내 선택")

        theirs.commit()

        // 기다린 뒤에도 내 응답에는 내 선택만 있다.
        assertThat(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}", "$requestId 2 ${menus[0]}")
    }

    @Test
    fun `같은 메뉴를 동시에 여러 번 골라도 기록은 한 건이고 실패가 없다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()

            val results = runConcurrently(THREADS) { select(requester, menus[round % 9]) }

            assertThat(outcomes(results, "선택 $round")).containsOnly(DONE)
            assertThat(results.map { it.getOrThrow().selectedCount }).containsOnly(1)
            assertThat(fixture.selectionRows()).describedAs("라운드 $round").containsExactly("$requestId 1 ${menus[round % 9]}")
        }
    }

    @Test
    fun `같은 메뉴의 선택과 해제가 동시에 와도 기록은 한 건을 넘지 않고 각 응답은 자기 요청의 결과를 담는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()
            val menuId = menus[round % 9]

            // 짝수 번째 요청은 고르고 홀수 번째 요청은 푼다.
            val results = runConcurrently(THREADS) { index -> select(requester, menuId, selected = index % 2 == 0) }

            assertThat(outcomes(results, "선택·해제 $round")).containsOnly(DONE)
            results.forEachIndexed { index, result ->
                // 응답은 회원 행 잠금을 쥔 채 읽으므로 방금 자기가 만든 상태다.
                assertThat(result.getOrThrow().menus.single { it.menuId == menuId }.selected)
                    .describedAs("라운드 $round 요청 $index")
                    .isEqualTo(index % 2 == 0)
            }
            val stored = fixture.selectionCount()
            assertThat(stored).describedAs("라운드 $round").isLessThanOrEqualTo(1)
            assertThat(board(requester).selectedCount).isEqualTo(stored)
        }
    }

    @Test
    fun `두 참여자가 동시에 고르고 풀어도 서로의 기록을 건드리지 않는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()

            val selected =
                runConcurrently(THREADS) { index ->
                    select(if (index < 4) requester else receiver, menus[index % 4])
                }
            assertThat(outcomes(selected, "선택 $round")).containsOnly(DONE)
            assertThat(fixture.selectionCount("member_id = 1")).isEqualTo(4)
            assertThat(fixture.selectionCount("member_id = 2")).isEqualTo(4)

            // 신청한 회원은 모두 풀고, 받은 회원은 같은 메뉴를 다시 고른다.
            val mixed =
                runConcurrently(THREADS) { index ->
                    if (index < 4) select(requester, menus[index % 4], selected = false) else select(receiver, menus[index % 4])
                }
            assertThat(outcomes(mixed, "해제·선택 $round")).containsOnly(DONE)
            assertThat(fixture.selectionCount("member_id = 1")).describedAs("라운드 $round").isZero()
            assertThat(fixture.selectionCount("member_id = 2")).describedAs("라운드 $round").isEqualTo(4)
        }
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `영구 삭제가 커밋되기 전에 온 상대의 선택은 기다렸다가 없는 신청으로 끝나고 기록을 남기지 않는다`() {
        select(requester, menus[0])
        select(receiver, menus[1])

        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val mine = pool.submit(Callable { runCatching { select(requester, menus[2]) } })
        assertWaitingForLock(mine, "남는 회원의 선택")
        // 삭제가 아직 커밋되지 않아 밖에서는 그대로 보인다. 선택이 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.selectionCount()).isEqualTo(2)

        purge.commit()

        assertCode(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), NOT_FOUND, "남는 회원의 선택")
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `영구 삭제가 커밋되기 전에 온 삭제되는 회원의 선택은 기다렸다가 회원 없음으로 끝난다`() {
        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val theirs = pool.submit(Callable { runCatching { select(receiver, menus[0]) } })
        assertWaitingForLock(theirs, "삭제되는 회원의 선택")

        purge.commit()

        assertCode(theirs.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MEMBER_GONE, "삭제되는 회원의 선택")
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `선택이 커밋되기 전에 온 영구 삭제는 기다렸다가 그 선택 기록까지 지운다`() {
        val select = holdOpen { select(requester, menus[0]) }
        val purge = pool.submit(Callable { runCatching { purgeService.purge(2, PURGE_ACTOR) } })
        assertWaitingForLock(purge, "영구 삭제")
        assertThat(fixture.requests.requestCount()).isEqualTo(1)

        assertThat(select.commit().selectedCount).isEqualTo(1)

        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isEqualTo(1)
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `선택과 영구 삭제가 계속 엇갈려도 지워진 신청을 가리키는 선택 기록이 남지 않는다`() {
        val survivorRequest = fixture.appointment(3, 4)
        select(MemberId(3), menus[0], id = survivorRequest)

        repeat(PURGE_ROUNDS) { round ->
            val stay = 100L + round * 2
            val purged = stay + 1
            fixture.deeper(stay)
            fixture.deeper(purged)
            val id = fixture.appointment(stay, purged)
            select(MemberId(stay), menus[8], id = id)

            val results =
                runConcurrently<Any>(5) { index ->
                    when (index) {
                        0 -> purgeService.purge(purged, PURGE_ACTOR)
                        1, 2 -> select(MemberId(stay), menus[index], id = id)
                        else -> select(MemberId(purged), menus[index], id = id, selected = index == 3)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("라운드 $round 영구 삭제").isNull()
            // 삭제보다 먼저 처리된 선택은 성공하고, 뒤에 처리된 선택은 없는 신청 또는 없는 회원으로 끝난다.
            assertThat(outcomes(results.drop(1), "라운드 $round")).isSubsetOf(DONE, NOT_FOUND, MEMBER_GONE)
            assertThat(fixture.selectionCount("coffee_chat_request_id = $id")).describedAs("라운드 $round").isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", purged)).isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", stay)).isEqualTo(1)
            assertThat(fixture.orphanRows()).describedAs("라운드 $round 고아 행").isZero()
        }

        // 무관한 약속의 기록은 끝까지 남는다.
        assertThat(fixture.selectionRows()).containsExactly("$survivorRequest 3 ${menus[0]}")
    }

    // ---------- 세트 교체 ----------

    @Test
    fun `두 운영진이 동시에 서로 다른 세트로 바꿔도 한 세트만 온전히 올라가고 메뉴 행이 불어나지 않는다`() {
        val setA = (1..9).map { "가 메뉴$it" }
        val setB = (1..9).map { "나 메뉴$it" }

        repeat(RACE_ROUNDS) { round ->
            val results =
                runConcurrently(4) { index ->
                    if (index % 2 == 0) replace(ORGANIZER_A, setA) else replace(ORGANIZER_B, setB)
                }

            assertThat(outcomes(results, "교체 $round")).containsOnly(DONE)
            // 각 응답은 기수 잠금을 쥔 채 읽으므로 자기가 올린 세트 그대로다.
            results.forEachIndexed { index, result ->
                assertThat(result.getOrThrow().menus.map { it.content })
                    .describedAs("라운드 $round 요청 $index")
                    .containsExactlyElementsOf(if (index % 2 == 0) setA else setB)
            }
            val active =
                jdbc.queryForList(
                    "select concat(display_order, ' ', content) from coffee_chat_talk_menus " +
                        "where cohort_id = 19 and display_order is not null order by display_order",
                    String::class.java,
                )
            assertThat(active)
                .describedAs("라운드 $round")
                .isIn(setA.mapIndexed { i, content -> "${i + 1} $content" }, setB.mapIndexed { i, content -> "${i + 1} $content" })
            // 처음 넣은 9개와 두 세트 18개. 같은 문구의 메뉴를 다시 쓰므로 반복해도 늘지 않는다.
            assertThat(fixture.menuCount()).describedAs("라운드 $round").isEqualTo(27)
        }
    }

    @Test
    fun `세트 교체와 선택이 동시에 와도 교착 없이 끝나고 선택 기록은 있는 메뉴만 가리킨다`() {
        val base = (1..9).map { "메뉴$it" }
        val other = (1..9).map { "다른 메뉴$it" }

        repeat(RACE_ROUNDS) { round ->
            val results =
                runConcurrently<Any>(5) { index ->
                    when (index) {
                        0 -> replace(ORGANIZER_A, if (round % 2 == 0) other else base)
                        1, 2 -> select(requester, menus[index])
                        else -> select(receiver, menus[index], selected = index == 3)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("라운드 $round 교체").isNull()
            // 교체보다 늦게 메뉴를 확인한 선택은 내려간 메뉴라 거절된다.
            assertThat(outcomes(results.drop(1), "라운드 $round")).isSubsetOf(DONE, MENU_NOT_FOUND)
            assertThat(fixture.orphanRows()).describedAs("라운드 $round 고아 행").isZero()
            assertThat(fixture.menuCount("display_order is not null")).isEqualTo(9)
        }
        assertThat(fixture.menuCount()).isEqualTo(18)
    }

    // ---------- 도우미 ----------

    private fun select(
        memberId: MemberId,
        menuId: Long,
        selected: Boolean = true,
        id: Long = requestId,
    ): CoffeeChatTalkMenuBoardResponse = selectionService.changeSelection(memberId, CoffeeChatRequestId(id), CoffeeChatTalkMenuId(menuId), selected)

    private fun board(memberId: MemberId): CoffeeChatTalkMenuBoardResponse = queryService.getBoard(memberId, CoffeeChatRequestId(requestId))

    private fun replace(
        organizerId: Long,
        contents: List<String>,
    ): CoffeeChatTalkMenuSetResponse = commandService.replaceMenus(MemberId(organizerId), contents)

    private fun clearSelections() {
        jdbc.execute("delete from coffee_chat_talk_menu_selections")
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
        /** 2026-12-29(화) 12:00 KST */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val ORGANIZER_A = 90L
        private const val ORGANIZER_B = 91L
        private const val THREADS = 8
        private const val RACE_ROUNDS = 20
        private const val PURGE_ROUNDS = 20
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        private const val DONE = "DONE"
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val MEMBER_GONE = "MEMBER-404-04"
        private const val MENU_NOT_FOUND = "COFFEE_CHAT_TALK_MENU-404-01"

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
            CoffeeChatTalkMenuMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
