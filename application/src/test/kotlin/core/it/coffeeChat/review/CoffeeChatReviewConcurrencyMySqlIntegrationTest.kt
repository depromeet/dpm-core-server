package core.it.coffeeChat.review

import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewQueryService
import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
import core.application.coffeeChat.review.presentation.response.CoffeeChatReviewStatusResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.CoffeeChatReviewTestFixture.Companion.met
import core.application.support.CoffeeChatReviewTestFixture.Companion.noShow
import core.application.support.MutableClock
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.review.CoffeeChatReviewMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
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
 * 실제 MySQL(배포 DDL)에서 두 당사자의 회원 행 잠금이 같은 약속의 후기 작성과 회원 영구 삭제를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 요청이 members 테이블의 InnoDB 잠금
 *   대기에 들어간 것을 확인하고, 앞 트랜잭션을 끝낸 뒤 두 번째 요청의 결과와 최종 상태를 본다.
 *   순차 실행으로는 통과할 수 없다. 두 번째 요청은 서비스가 선언한 격리 수준으로 실행되므로, 잠금을 기다린 뒤에
 *   앞 트랜잭션의 커밋(먼저 저장된 후기, 지워진 신청)을 실제로 읽는지도 함께 드러난다.
 * - 반복 경합 테스트: 여러 스레드가 동시에 요청해도 (약속, 작성자)의 후기가 한 건을 넘지 않고, 지워진 신청을 가리키는
 *   후기가 남지 않는지 본다. 업무 규칙으로 거절된 요청 외의 실패(교착, 잠금 대기 초과, 유니크·외래키 오류)는
 *   하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatReviewMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatReviewConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatReviewCommandService

    @Autowired lateinit var queryService: CoffeeChatReviewQueryService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatReviewMySqlFixture
    private lateinit var pool: ExecutorService
    private var requestId = 0L

    private val requester = MemberId(1)
    private val receiver = MemberId(2)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatReviewMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..4L).forEach { fixture.deeper(it) }
        requestId = fixture.appointment(1, 2)
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    // ---------- 같은 약속의 작성 대 작성 ----------

    @Test
    fun `같은 작성자의 첫 요청이 커밋되기 전에 온 두 번째 요청은 회원 행에서 기다렸다가 409-04 로 끝나고 한 건만 남는다`() {
        val first = holdOpen { write(requester, met(listOf(COMFORTABLE), "먼저 온 글")) }
        val second = pool.submit(Callable { runCatching { write(requester, met(listOf(WELL_PREPARED), "늦게 온 글")) } })
        assertWaitingForLock(second, "두 번째 작성")
        // 첫 요청이 아직 커밋되지 않아 밖에서는 후기가 없다. 두 번째 요청이 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.reviewCount()).isZero()

        assertThat(first.commit().myReview.comment).isEqualTo("먼저 온 글")

        assertCode(second.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), ALREADY_WRITTEN, "두 번째 작성")
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 먼저 온 글")
        assertThat(fixture.keywordCount()).isEqualTo(1)
    }

    @Test
    fun `만난 후기가 커밋되기 전에 온 같은 작성자의 노쇼 접수도 기다렸다가 409-04 로 끝난다`() {
        val first = holdOpen { write(receiver, met(listOf(COMFORTABLE), "만났어요")) }
        val second = pool.submit(Callable { runCatching { write(receiver, noShow()) } })
        assertWaitingForLock(second, "노쇼 접수")

        first.commit()

        assertCode(second.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), ALREADY_WRITTEN, "노쇼 접수")
        assertThat(fixture.reviewRows()).containsExactly("$requestId 2 MET [COMFORTABLE] 만났어요")
    }

    @Test
    fun `첫 요청이 롤백되면 기다리던 같은 작성자의 두 번째 요청이 저장된다`() {
        val first =
            holdOpen<CoffeeChatReviewStatusResponse, Unit>({ write(requester, met(listOf(COMFORTABLE), "되돌아갈 글")) }) {
                throw IllegalStateException("작성 후처리 실패")
            }
        val second = pool.submit(Callable { runCatching { write(requester, met(listOf(WELL_PREPARED), "늦게 온 글")) } })
        assertWaitingForLock(second, "두 번째 작성")

        assertThat(runCatching { first.commit() }.exceptionOrNull()).hasRootCauseInstanceOf(IllegalStateException::class.java)

        assertThat(second.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().myReview.comment).isEqualTo("늦게 온 글")
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [WELL_PREPARED] 늦게 온 글")
    }

    @Test
    fun `상대의 작성이 커밋되기 전에 온 내 작성도 같은 약속이면 기다렸다가 각자 한 건씩 남긴다`() {
        val theirs = holdOpen { write(receiver, noShow()) }
        val mine = pool.submit(Callable { runCatching { write(requester, met(listOf(COMFORTABLE), "내 글")) } })
        assertWaitingForLock(mine, "내 작성")

        theirs.commit()

        // 기다린 뒤의 내 응답은 방금 커밋된 상대의 작성 여부를 본다. 상대의 내용은 없다.
        val response = mine.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(response.myReview.comment).isEqualTo("내 글")
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(response.counterpartReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 내 글", "$requestId 2 NO_SHOW [] null")
    }

    @Test
    fun `같은 작성자의 요청이 동시에 여러 건 와도 한 건만 성공하고 나머지는 409-04 다`() {
        repeat(RACE_ROUNDS) { round ->
            val id = fixture.appointment(1, 2)

            val results = runConcurrently(THREADS) { index -> write(requester, if (index % 2 == 0) met(comment = "글 $index") else noShow(), id) }

            val outcomes = outcomes(results, "라운드 $round")
            assertThat(outcomes.count { it == DONE }).describedAs("라운드 $round $outcomes").isEqualTo(1)
            assertThat(outcomes.filter { it != DONE }).describedAs("라운드 $round").containsOnly(ALREADY_WRITTEN)
            assertThat(fixture.reviewCount("coffee_chat_request_id = $id")).describedAs("라운드 $round").isEqualTo(1)
            // 남은 한 건은 성공한 요청이 보낸 그대로다.
            val winner = results.indexOfFirst { it.isSuccess }
            val stored = status(requester, id).myReview
            assertThat(stored).describedAs("라운드 $round").isEqualTo(results[winner].getOrThrow().myReview)
            if (winner % 2 == 0) {
                assertThat(stored.comment).isEqualTo("글 $winner")
            } else {
                assertThat(stored.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
            }
        }
        // 노쇼가 이긴 라운드에는 키워드가 없고 만난 후기가 이긴 라운드에는 한 개다.
        assertThat(fixture.keywordCount()).isEqualTo(fixture.reviewCount("review_type = 'MET'"))
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `두 당사자의 요청이 동시에 여러 건 와도 각자 한 건씩만 남는다`() {
        repeat(RACE_ROUNDS) { round ->
            val id = fixture.appointment(1, 2)

            val results = runConcurrently(THREADS) { index -> write(if (index < THREADS / 2) requester else receiver, met(comment = "글 $index"), id) }

            val outcomes = outcomes(results, "라운드 $round")
            assertThat(outcomes.take(THREADS / 2).count { it == DONE }).describedAs("라운드 $round 신청자 $outcomes").isEqualTo(1)
            assertThat(outcomes.drop(THREADS / 2).count { it == DONE }).describedAs("라운드 $round 받은 회원 $outcomes").isEqualTo(1)
            assertThat(outcomes.filter { it != DONE }).containsOnly(ALREADY_WRITTEN)
            assertThat(fixture.reviewCount("coffee_chat_request_id = $id and writer_member_id = 1")).isEqualTo(1)
            assertThat(fixture.reviewCount("coffee_chat_request_id = $id and writer_member_id = 2")).isEqualTo(1)
        }
        assertThat(fixture.reviewCount()).isEqualTo(RACE_ROUNDS * 2)
        assertThat(fixture.keywordCount()).isEqualTo(RACE_ROUNDS * 2)
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `영구 삭제가 커밋되기 전에 온 상대의 작성은 기다렸다가 없는 신청으로 끝나고 후기를 남기지 않는다`() {
        write(receiver, met(listOf(COMFORTABLE), "지워질 회원의 글"))

        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val mine = pool.submit(Callable { runCatching { write(requester, met(listOf(WELL_PREPARED), "남는 회원의 글")) } })
        assertWaitingForLock(mine, "남는 회원의 작성")
        // 삭제가 아직 커밋되지 않아 밖에서는 그대로 보인다. 작성이 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.reviewCount()).isEqualTo(1)
        assertThat(fixture.requests.requestCount()).isEqualTo(1)

        purge.commit()

        assertCode(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), NOT_FOUND, "남는 회원의 작성")
        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isEqualTo(1)
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `영구 삭제가 커밋되기 전에 온 삭제되는 회원의 작성은 기다렸다가 회원 없음으로 끝난다`() {
        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val theirs = pool.submit(Callable { runCatching { write(receiver, noShow()) } })
        assertWaitingForLock(theirs, "삭제되는 회원의 작성")

        purge.commit()

        assertCode(theirs.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MEMBER_GONE, "삭제되는 회원의 작성")
        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `영구 삭제가 롤백되면 기다리던 작성이 저장된다`() {
        val purge = holdOpen<Unit, Unit>({ purgeService.purge(2, PURGE_ACTOR) }) { throw IllegalStateException("삭제 후처리 실패") }
        val mine = pool.submit(Callable { runCatching { write(requester, met(listOf(COMFORTABLE), "남는 회원의 글")) } })
        assertWaitingForLock(mine, "작성")

        assertThat(runCatching { purge.commit() }.exceptionOrNull()).hasRootCauseInstanceOf(IllegalStateException::class.java)

        assertThat(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 남는 회원의 글")
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isEqualTo(1)
    }

    @Test
    fun `남는 회원의 작성이 커밋되기 전에 온 상대의 영구 삭제는 기다렸다가 그 후기까지 지운다`() {
        val write = holdOpen { write(requester, met(listOf(COMFORTABLE, WELL_PREPARED), "남는 회원의 글")) }
        val purge = pool.submit(Callable { runCatching { purgeService.purge(2, PURGE_ACTOR) } })
        assertWaitingForLock(purge, "영구 삭제")
        assertThat(fixture.requests.requestCount()).isEqualTo(1)

        assertThat(write.commit().myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)

        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isEqualTo(1)
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `삭제되는 회원의 작성이 커밋되기 전에 온 영구 삭제도 기다렸다가 그 후기까지 지운다`() {
        val write = holdOpen { write(receiver, met(listOf(COMFORTABLE), "지워질 회원의 글")) }
        val purge = pool.submit(Callable { runCatching { purgeService.purge(2, PURGE_ACTOR) } })
        assertWaitingForLock(purge, "영구 삭제")

        write.commit()

        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `작성과 영구 삭제가 계속 엇갈려도 지워진 신청을 가리키는 후기가 남지 않는다`() {
        val survivorRequest = fixture.appointment(3, 4)
        write(MemberId(3), met(listOf(COMFORTABLE), "끝까지 남는 글"), survivorRequest)

        repeat(PURGE_ROUNDS) { round ->
            val stay = 100L + round * 2
            val purged = stay + 1
            fixture.deeper(stay)
            fixture.deeper(purged)
            val id = fixture.appointment(stay, purged)

            val results =
                runConcurrently<Any>(5) { index ->
                    when (index) {
                        0 -> purgeService.purge(purged, PURGE_ACTOR)
                        1, 2 -> write(MemberId(stay), met(comment = "남는 회원 $index"), id)
                        else -> write(MemberId(purged), if (index == 3) met(comment = "지워질 회원") else noShow(), id)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("라운드 $round 영구 삭제").isNull()
            // 삭제보다 먼저 처리된 작성은 성공하거나 이미 작성이고, 뒤에 처리된 작성은 없는 신청 또는 없는 회원으로 끝난다.
            assertThat(outcomes(results.drop(1), "라운드 $round")).isSubsetOf(DONE, ALREADY_WRITTEN, NOT_FOUND, MEMBER_GONE)
            assertThat(fixture.reviewCount("coffee_chat_request_id = $id")).describedAs("라운드 $round").isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", purged)).isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", stay)).isEqualTo(1)
            assertThat(fixture.orphanRows()).describedAs("라운드 $round 고아 행").isZero()
        }

        // 무관한 약속의 후기는 끝까지 남는다.
        assertThat(fixture.reviewRows()).containsExactly("$survivorRequest 3 MET [COMFORTABLE] 끝까지 남는 글")
        assertThat(fixture.keywordCount()).isEqualTo(1)
    }

    // ---------- 도우미 ----------

    private fun write(
        memberId: MemberId,
        body: CoffeeChatReviewWriteRequest,
        id: Long = requestId,
    ): CoffeeChatReviewStatusResponse = commandService.write(memberId, CoffeeChatRequestId(id), body)

    private fun status(
        memberId: MemberId,
        id: Long,
    ): CoffeeChatReviewStatusResponse = queryService.getStatus(memberId, CoffeeChatRequestId(id))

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
     * 서비스 메서드는 이 바깥 트랜잭션에 참여하므로, 서비스가 잡은 잠금이 [HeldTransaction.commit] 까지 유지된다.
     */
    private fun <T : Any> holdOpen(action: () -> T): HeldTransaction<T> = holdOpen(action) { it }

    /**
     * [action] 을 실행한 뒤 멈춰 두었다가, [HeldTransaction.commit] 이 불리면 같은 트랜잭션에서 [beforeCommit] 을 마저
     * 실행하고 커밋한다. [beforeCommit] 이 예외를 던지면 트랜잭션이 롤백된다.
     */
    private fun <A, T : Any> holdOpen(
        action: () -> A,
        beforeCommit: (A) -> T,
    ): HeldTransaction<T> {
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
                        beforeCommit(value)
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
        while (lockWaiters() < 1 && !request.isDone && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        assertThat(request.isDone).describedAs("$description 요청은 앞 트랜잭션이 끝날 때까지 끝나면 안 된다").isFalse()
        assertThat(lockWaiters()).describedAs("$description 요청이 members 행 잠금 대기 중").isGreaterThanOrEqualTo(1)
        // 잠금 대기에 들어간 뒤에도 잠시 그대로인지 한 번 더 본다.
        Thread.sleep(LOCK_HOLD_PROOF_MILLIS)
        assertThat(request.isDone).describedAs("$description 요청은 잠금이 풀리기 전에 끝나면 안 된다").isFalse()
    }

    /** 이 스키마의 members 테이블 잠금을 기다리는 요청 수. */
    private fun lockWaiters(): Int =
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
        /** 2027-01-05(화) 12:00 KST. 기본 약속(2027-01-04 19:00 KST)의 작성 기간 안이다. */
        private val NOW: Instant = Instant.parse("2027-01-05T03:00:00Z")
        private const val THREADS = 8
        private const val RACE_ROUNDS = 20
        private const val PURGE_ROUNDS = 20
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        private const val DONE = "DONE"
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val MEMBER_GONE = "MEMBER-404-04"
        private const val ALREADY_WRITTEN = "COFFEE_CHAT_REVIEW-409-04"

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
            CoffeeChatReviewMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
