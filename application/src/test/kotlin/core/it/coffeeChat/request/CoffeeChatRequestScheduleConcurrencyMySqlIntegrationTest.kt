package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleProcessor
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.notification.push.application.service.InboxPushRecoveryService
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.FakeInboxPushProvider
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.port.outbound.NotificationPersistencePort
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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 실제 MySQL(배포 DDL)에서 두 당사자의 회원 행 잠금이 주기 작업(만료 전환, 무응답 안내, 자동 응답 리마인드, 만남 리마인드)을
 * 수락·거절·철회, 직접 콕 찌르기, 같은 작업의 다른 실행, 회원 영구 삭제와 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 처리가 InnoDB 잠금 대기에 들어간 것을 확인하고,
 *   앞 트랜잭션을 끝낸 뒤 두 번째 처리의 결과와 최종 상태를 본다. 순차 실행으로는 통과할 수 없다.
 *   만료 작업과 응답은 서로 다른 시각을 읽고 들어온 상황(응답은 기한 직전, 만료 작업은 기한 직후)을 시계를 옮겨 만든다.
 * - 반복 경합 테스트: 여러 스레드가 같은 신청을 동시에 처리해도 신청마다 결과가 하나이고 알림·발송 작업이 한 건인지 본다.
 *   업무 규칙으로 거절된 요청 외의 실패(교착, 잠금 대기 초과, 중복 키, 외래키 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatRequestScheduleConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var processor: CoffeeChatRequestScheduleProcessor

    @Autowired lateinit var schedule: CoffeeChatRequestScheduleService

    @Autowired lateinit var nudgeService: CoffeeChatRequestNudgeService

    @Autowired lateinit var responseService: CoffeeChatRequestResponseService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var recovery: InboxPushRecoveryService

    @Autowired lateinit var provider: FakeInboxPushProvider

    @Autowired lateinit var tokens: NotificationPersistencePort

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
        provider.reset()
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    // ---------- 만료 작업 대 수락·거절·철회 ----------

    @Test
    fun `수락 거절 철회가 먼저 회원 행을 잠그면 만료 작업은 기다렸다가 다시 읽어 만료로 덮지 않는다`() {
        responses().forEach { (description, expectedStatus, action) ->
            clearRequests()
            // 응답 기한이 1초 남은 신청. 응답은 기한 안에 들어왔다.
            val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(WEEK).plusSeconds(1))
            clock.now = NOW
            val response = holdOpen { action(CoffeeChatRequestId(id)) }

            // 그 사이 기한이 지나 만료 작업이 이 신청을 후보로 읽었다.
            clock.now = NOW.plusSeconds(1)
            assertThat(expireCandidateIds()).describedAs(description).containsExactly(id)
            val expire = pool.submit(Callable { runCatching { processor.expire(candidate(id, 1, 2)) } })
            assertWaitingForLock(expire, "$description 뒤 만료")

            response.commit()

            assertThat(expire.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()).describedAs("$description 뒤 만료").isFalse()
            val row = fixture.requestRow(id)
            assertThat(row["status"]).describedAs(description).isEqualTo(expectedStatus)
            assertThat(row["status_changed_at"]).describedAs(description).isEqualTo(fixture.utc(NOW))
            assertThat(fixture.notificationCount("type = 'REQUEST_EXPIRED'")).describedAs(description).isZero()
            assertThat(fixture.notificationCount()).describedAs(description).isGreaterThan(0)
        }
    }

    @Test
    fun `만료 작업이 먼저 회원 행을 잠그면 수락 거절 철회는 기다렸다가 다시 읽어 409-07 로 끝나고 만료를 되돌리지 않는다`() {
        responses().forEach { (description, _, action) ->
            clearRequests()
            // 응답 기한이 정확히 지금인 신청.
            val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(WEEK))
            clock.now = NOW
            val expire = holdOpen { processor.expire(candidate(id, 1, 2)) }

            // 응답은 기한 직전의 시각을 읽고 들어왔다. 기다리지 않고 판정했다면 통과했을 요청이다.
            clock.now = NOW.minusSeconds(1)
            val response = pool.submit(Callable { runCatching { action(CoffeeChatRequestId(id)) } })
            assertWaitingForLock(response, description)
            // 만료가 아직 커밋되지 않아 밖에서는 대기로 보인다.
            assertThat(fixture.requestRow(id)["status"]).isEqualTo("PENDING")

            assertThat(expire.commit()).describedAs("만료").isTrue()

            assertCode(response.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), EXPIRED, description)
            val row = fixture.requestRow(id)
            assertThat(row["status"]).describedAs(description).isEqualTo("EXPIRED")
            assertThat(row["status_changed_at"]).describedAs(description).isEqualTo(fixture.utc(NOW))
            assertThat(row["confirmed_start_at"]).isNull()
            assertThat(row["reject_reason"]).isNull()
            assertThat(notificationTypes()).describedAs(description).containsExactly("1 REQUEST_EXPIRED")
            assertThat(fixture.pushDeliveryCount()).describedAs(description).isEqualTo(1)
        }
    }

    @Test
    fun `만료 작업과 수락 거절 철회가 기한 근처에서 동시에 와도 신청마다 결과는 하나이고 그 결과의 알림만 남는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(WEEK))
            val requestId = CoffeeChatRequestId(id)
            // 시계는 하나라 스레드마다 다른 시각을 줄 수 없다. 기한이 된 시각으로 두면 응답은 어느 순서로 오든 만료로 거절돼야 하고,
            // 겹쳐 실행된 만료 작업은 한 번만 바꿔야 한다. 서로 다른 시각을 읽은 경우는 위의 순서를 고정한 두 테스트가 본다.
            clock.now = NOW
            val tasks =
                listOf<() -> Any>(
                    { processor.expire(candidate(id, 1, 2)) },
                    { processor.expire(candidate(id, 1, 2)) },
                    { responseService.accept(receiver, requestId, CoffeeChatRequestAcceptRequest(MONDAY_19)) },
                    { responseService.reject(receiver, requestId, CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.NO_CAPACITY, null)) },
                    { responseService.withdraw(requester, requestId) },
                )

            val results = runConcurrently(tasks.size) { index -> tasks[index]() }

            val outcomes = outcomes(results, "회차 $round")
            // 만료 작업 둘 가운데 하나만 바꿨고, 응답은 모두 만료로 거절됐다.
            assertThat(results.take(2).map { it.getOrThrow() }).describedAs("회차 $round").containsExactlyInAnyOrder(true, false)
            assertThat(outcomes.drop(2)).describedAs("회차 $round").containsOnly(EXPIRED)
            assertThat(fixture.requestRow(id)["status"]).isEqualTo("EXPIRED")
            assertThat(notificationTypes()).describedAs("회차 $round").containsExactly("1 REQUEST_EXPIRED")
            assertThat(fixture.pushDeliveryCount()).describedAs("회차 $round").isEqualTo(1)
        }
    }

    // ---------- 자동 응답 리마인드 대 직접 콕 찌르기 ----------

    @Test
    fun `콕 찌르기가 먼저 회원 행을 잠그면 자동 리마인드는 기다렸다가 방금 찌른 기록을 읽고 보내지 않는다`() {
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)))

        val nudge = holdOpen { nudgeService.nudge(requester, CoffeeChatRequestId(id)) }
        val remind = pool.submit(Callable { runCatching { processor.remindResponse(candidate(id, 1, 2)) } })
        assertWaitingForLock(remind, "자동 리마인드")
        // 찌른 기록이 아직 커밋되지 않았다. 리마인드가 기다리지 않고 판정했다면 푸시가 나갔을 상태다.
        assertThat(fixture.reminderCount()).isZero()

        nudge.commit()

        assertThat(remind.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()).isFalse()
        assertThat(reminderKinds()).containsExactly("$id NUDGE")
        assertThat(notificationTypes()).containsExactly("2 REQUEST_NUDGED")
        assertThat(fixture.pushDeliveryCount()).isZero()
    }

    @Test
    fun `자동 리마인드가 먼저 회원 행을 잠그면 콕 찌르기는 기다렸다가 처리되고 받은 회원에게 가는 푸시는 한 건뿐이다`() {
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)))

        val remind = holdOpen { processor.remindResponse(candidate(id, 1, 2)) }
        val nudge = pool.submit(Callable { runCatching { nudgeService.nudge(requester, CoffeeChatRequestId(id)) } })
        assertWaitingForLock(nudge, "콕 찌르기")

        assertThat(remind.commit()).isTrue()

        assertThat(nudge.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).isNull()
        assertThat(reminderKinds()).containsExactly("$id NUDGE", "$id RESPONSE_REMINDER")
        assertThat(notificationTypes()).containsExactly("2 REQUEST_NUDGED", "2 REQUEST_RESPONSE_REMINDER")
        // 직접 콕 찌르기는 알림함에만 남으므로 푸시는 자동 리마인드의 한 건이다.
        assertThat(fixture.pushDeliveryCount()).isEqualTo(1)
        // 그 뒤의 주기에서 자동 리마인드가 다시 나가지 않는다.
        clock.now = NOW.plus(Duration.ofHours(30))
        assertThat(schedule.remindResponse()).isZero()
        assertThat(fixture.pushDeliveryCount()).isEqualTo(1)
    }

    @Test
    fun `자동 리마인드와 콕 찌르기가 동시에 와도 교착 없이 끝나고 푸시는 많아야 한 건이다`() {
        var remindedFirst = 0
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)))
            val tasks =
                listOf<() -> Any>(
                    { processor.remindResponse(candidate(id, 1, 2)) },
                    { processor.remindResponse(candidate(id, 1, 2)) },
                    { nudgeService.nudge(requester, CoffeeChatRequestId(id)) },
                    { nudgeService.nudge(requester, CoffeeChatRequestId(id)) },
                )

            val results = runConcurrently(tasks.size) { index -> tasks[index]() }

            val outcomes = outcomes(results, "회차 $round")
            // 콕 찌르기는 한 번만 되고 나머지는 이미 찔렀다는 응답이다.
            assertThat(outcomes.drop(2)).describedAs("회차 $round").containsExactlyInAnyOrder(DONE, ALREADY_NUDGED)
            val reminded = results.take(2).count { it.getOrThrow() == true }
            assertThat(reminded).describedAs("회차 $round").isLessThanOrEqualTo(1)
            assertThat(fixture.reminderCount("kind = 'NUDGE'")).isEqualTo(1)
            assertThat(fixture.reminderCount("kind = 'RESPONSE_REMINDER'")).describedAs("회차 $round").isEqualTo(reminded)
            assertThat(fixture.notificationCount("type = 'REQUEST_NUDGED'")).isEqualTo(1)
            assertThat(fixture.notificationCount("type = 'REQUEST_RESPONSE_REMINDER'")).isEqualTo(reminded)
            assertThat(fixture.pushDeliveryCount()).describedAs("회차 $round").isEqualTo(reminded)
            remindedFirst += reminded
        }
        // 리마인드가 먼저 잠금을 얻은 회차에서만 리마인드가 남는다. 어느 쪽이 먼저든 위의 불변식은 같다.
        assertThat(remindedFirst).isBetween(0, RACE_ROUNDS)
    }

    // ---------- 같은 주기 작업의 동시 실행 ----------

    @Test
    fun `같은 처리가 겹쳐 실행되면 뒤의 실행은 회원 행에서 기다렸다가 이미 처리된 것을 보고 아무것도 남기지 않는다`() {
        jobs().forEach { job ->
            clearRequests()
            clock.now = job.now
            val id = job.seed()
            val candidate = candidate(id, 1, 2)

            val first = holdOpen { job.process(candidate) }
            val second = pool.submit(Callable { runCatching { job.process(candidate) } })
            assertWaitingForLock(second, "겹친 ${job.name}")

            assertThat(first.commit()).describedAs(job.name).isTrue()

            assertThat(second.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()).describedAs("겹친 ${job.name}").isFalse()
            assertThat(notificationTypes()).describedAs(job.name).containsExactlyElementsOf(job.notifications)
            assertThat(fixture.pushDeliveryCount()).describedAs(job.name).isEqualTo(job.deliveries)
            assertThat(reminderKinds()).describedAs(job.name).containsExactlyElementsOf(job.records(id))
        }
    }

    @Test
    fun `주기 작업 여러 개가 같은 신청들을 동시에 처리해도 신청마다 한 번만 처리되고 교착이나 중복 키 오류가 없다`() {
        // 같은 회원이 여러 신청에 걸쳐 있고, 신청자와 받은 회원의 ID 순서도 섞여 있다.
        val pairs = listOf(1L to 2L, 2L to 3L, 3L to 1L, 4L to 1L, 2L to 5L, 6L to 5L)
        jobs().forEach { job ->
            repeat(JOB_ROUNDS) { round ->
                clearRequests()
                clock.now = job.now
                val candidates = pairs.map { (from, to) -> candidate(job.seed(from, to), from, to) }

                val results =
                    runConcurrently(WORKERS) { worker ->
                        // 실행자마다 도는 순서를 달리해 잠금 순서가 엇갈릴 기회를 만든다.
                        val order = if (worker % 2 == 0) candidates else candidates.reversed()
                        order.associate { it.requestId.value to job.process(it) }
                    }

                val processed = results.map { it.getOrThrow() }
                candidates.forEach { candidate ->
                    assertThat(processed.count { it.getValue(candidate.requestId.value) })
                        .describedAs("${job.name} 회차 $round 신청 ${candidate.requestId}")
                        .isEqualTo(1)
                }
                assertThat(fixture.notificationCount()).describedAs("${job.name} 회차 $round").isEqualTo(pairs.size * job.notifications.size)
                assertThat(fixture.pushDeliveryCount()).describedAs("${job.name} 회차 $round").isEqualTo(pairs.size * job.deliveries)
                assertThat(fixture.reminderCount()).describedAs("${job.name} 회차 $round").isEqualTo(pairs.size * job.records(0).size)
            }
        }
    }

    @Test
    fun `서로 다른 주기 작업과 콕 찌르기가 같은 신청에 동시에 와도 종류마다 한 번씩만 처리된다`() {
        repeat(RACE_ROUNDS) { round ->
            clearRequests()
            val id = fixture.request(requesterId = 2, receiverId = 1, requestedAt = NOW.minus(Duration.ofHours(72)))
            val candidate = candidate(id, 2, 1)
            val tasks =
                listOf<() -> Any>(
                    { schedule.noticeNoResponse() },
                    { schedule.noticeNoResponse() },
                    { schedule.remindResponse() },
                    { schedule.remindResponse() },
                    { processor.noticeNoResponse(candidate) },
                    { processor.remindResponse(candidate) },
                    { nudgeService.nudge(MemberId(2), CoffeeChatRequestId(id)) },
                )

            val results = runConcurrently(tasks.size) { index -> tasks[index]() }

            assertThat(outcomes(results, "회차 $round")).describedAs("회차 $round").containsOnly(DONE)
            assertThat(fixture.reminderCount("kind = 'NO_RESPONSE_NOTICE'")).describedAs("회차 $round").isEqualTo(1)
            assertThat(fixture.reminderCount("kind = 'NUDGE'")).isEqualTo(1)
            assertThat(fixture.reminderCount("kind = 'RESPONSE_REMINDER'")).isLessThanOrEqualTo(1)
            assertThat(fixture.notificationCount("type = 'REQUEST_NO_RESPONSE'")).isEqualTo(1)
            assertThat(fixture.notificationCount("type = 'REQUEST_NUDGED'")).isEqualTo(1)
            assertThat(fixture.pushDeliveryCount()).describedAs("회차 $round").isEqualTo(fixture.reminderCount("kind = 'RESPONSE_REMINDER'"))
        }
    }

    // ---------- 리마인드 대 회원 영구 삭제 ----------

    @Test
    fun `리마인드가 먼저 회원 행을 잠그면 영구 삭제는 기다렸다가 방금 남긴 처리 기록과 발송 작업까지 지운다`() {
        listOf(1L to "신청자", 2L to "받은 회원").forEach { (purged, description) ->
            clearRequests()
            tokens.save(NotificationToken.create(receiver, "device-2-$purged"))
            val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)))

            val remind = holdOpen { processor.remindResponse(candidate(id, 1, 2)) }
            val purge = pool.submit(Callable { runCatching { purgeService.purge(purged, PURGE_ACTOR) } })
            assertWaitingForLock(purge, "$description 영구 삭제")

            assertThat(remind.commit()).isTrue()

            // 삭제는 잠금을 얻은 뒤에 신청을 찾으므로 방금 남긴 처리 기록까지 지운다. 외래키 오류로 실패하지 않는다.
            assertThat(purge.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull()).describedAs("$description 영구 삭제").isNull()
            assertNoTraceOf(purged)
            assertThat(fixture.requestCount()).isZero()
            assertThat(fixture.reminderCount()).describedAs("$description 삭제 뒤 처리 기록").isZero()
            // 받은 회원이 남아 있으면 리마인드 알림과 발송 작업도 남지만, 신청이 없어졌으므로 발송 직전에 걸러진다.
            assertThat(fixture.pushDeliveryCount()).describedAs("$description 삭제 뒤 발송 작업").isEqualTo(if (purged == 1L) 1 else 0)
            recovery.processDue()
            assertThat(provider.sentTokens).describedAs("$description 삭제 뒤 푸시").isEmpty()
            assertThat(fixture.pushDeliveryCount("d.status = 'PENDING'")).isZero()
            // 다음 회차를 위해 지운 회원을 다시 만든다.
            fixture.deeper(purged)
        }
    }

    @Test
    fun `영구 삭제가 먼저 회원 행을 잠그면 주기 작업과 콕 찌르기는 기다렸다가 아무것도 남기지 않고 끝난다`() {
        val jobs = jobs()
        val actions =
            jobs.map { job -> LateAction(job.name, job) { id -> job.process(candidate(id, 1, 2)) } } +
                // 콕 찌르기의 대상은 응답 리마인드와 같은 48시간째 응답이 없는 신청이다.
                LateAction(NUDGE, jobs.single { it.name == "응답 리마인드" }) { id -> nudgeService.nudge(requester, CoffeeChatRequestId(id)) }
        listOf(1L, 2L).forEach { purged ->
            actions.forEach { late ->
                val description = late.description
                val job = late.job
                val action = late.action
                clearRequests()
                clock.now = job.now
                val id = job.seed()

                val purge = holdOpen { purgeService.purge(purged, PURGE_ACTOR) }
                val waiting = pool.submit(Callable { runCatching { action(id) } })
                assertWaitingForLock(waiting, "회원 $purged 삭제 중 $description")

                purge.commit()

                val result = waiting.get(WAIT_SECONDS, TimeUnit.SECONDS)
                if (description == NUDGE) {
                    // 신청자가 지워졌으면 없는 회원, 받은 회원이 지워졌으면 함께 지워진 신청이다.
                    assertCode(result.exceptionOrNull(), if (purged == 1L) MEMBER_GONE else NOT_FOUND, "회원 $purged 삭제 뒤 $description")
                } else {
                    assertThat(result.getOrThrow()).describedAs("회원 $purged 삭제 뒤 $description").isEqualTo(false)
                }
                assertNoTraceOf(purged)
                assertThat(fixture.requestCount()).isZero()
                assertThat(fixture.reminderCount()).describedAs("회원 $purged 삭제 뒤 $description").isZero()
                assertThat(fixture.notificationCount()).describedAs("회원 $purged 삭제 뒤 $description").isZero()
                assertThat(fixture.pushDeliveryCount()).isZero()
                fixture.deeper(purged)
            }
        }
    }

    @Test
    fun `회원 영구 삭제와 그 회원이 낀 신청들의 주기 작업이 동시에 와도 교착이나 외래키 오류 없이 끝나고 고아 행이 남지 않는다`() {
        repeat(PURGE_ROUNDS) { round ->
            clearRequests()
            clock.now = EVE_AT
            // 회원 2 가 낀 신청: 기한이 지난 것, 48시간째 응답이 없는 것(받은 쪽·보낸 쪽), 내일 약속이 확정된 것.
            val overdue = fixture.request(requesterId = 1, receiverId = 2, requestedAt = EVE_AT.minus(Duration.ofDays(8)))
            val received = fixture.request(requesterId = 3, receiverId = 2, requestedAt = EVE_AT.minus(Duration.ofHours(50)))
            val sent = fixture.request(requesterId = 2, receiverId = 4, requestedAt = EVE_AT.minus(Duration.ofHours(50)))
            val meeting =
                fixture.request(requesterId = 2, receiverId = 5, status = "CONFIRMED", requestedAt = EVE_AT.minus(Duration.ofDays(3)))
            // 회원 2 와 무관한 신청은 그대로 처리돼야 한다.
            val unrelated = fixture.request(requesterId = 6, receiverId = 7, requestedAt = EVE_AT.minus(Duration.ofHours(50)))
            val tasks =
                listOf<() -> Any>(
                    { purgeService.purge(2, PURGE_ACTOR) },
                    { processor.expire(candidate(overdue, 1, 2)) },
                    { processor.noticeNoResponse(candidate(received, 3, 2)) },
                    { processor.remindResponse(candidate(received, 3, 2)) },
                    { processor.remindResponse(candidate(sent, 2, 4)) },
                    { nudgeService.nudge(MemberId(3), CoffeeChatRequestId(received)) },
                    { processor.remindMeeting(candidate(meeting, 2, 5), CoffeeChatReminderKind.MEETING_EVE) },
                    { processor.remindResponse(candidate(unrelated, 6, 7)) },
                )

            val results = runConcurrently(tasks.size) { index -> tasks[index]() }

            // 삭제와 주기 작업은 실패하지 않는다. 콕 찌르기만 지워진 신청(404)으로 끝날 수 있다.
            val outcomes = outcomes(results, "회차 $round")
            assertThat(outcomes.filterIndexed { index, _ -> index != 5 }).describedAs("회차 $round").containsOnly(DONE)
            assertThat(outcomes[5]).describedAs("회차 $round 콕 찌르기").isIn(DONE, NOT_FOUND)
            assertNoTraceOf(2)
            assertThat(fixture.requestCount()).describedAs("회차 $round").isEqualTo(1)
            assertThat(reminderKinds()).describedAs("회차 $round").containsExactly("$unrelated RESPONSE_REMINDER")
            assertThat(fixture.orphanRows()).describedAs("회차 $round 고아 행").isZero()
            assertThat(fixture.count("select count(*) from members where member_id between 1 and $MEMBER_COUNT"))
                .isEqualTo(MEMBER_COUNT.toInt() - 1)
            fixture.deeper(2)
        }
    }

    /** 수락·거절·철회와 그 뒤의 상태. 수락과 거절은 받은 회원이, 철회는 신청한 회원이 한다. */
    private fun responses(): List<Triple<String, String, (CoffeeChatRequestId) -> Any>> =
        listOf(
            Triple("수락", "CONFIRMED") { id -> responseService.accept(receiver, id, CoffeeChatRequestAcceptRequest(MONDAY_19)) },
            Triple("거절", "REJECTED") { id ->
                responseService.reject(receiver, id, CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.NO_CAPACITY, null))
            },
            Triple("철회", "WITHDRAWN") { id -> responseService.withdraw(requester, id) },
        )

    /**
     * 주기 작업 하나의 준비와 기대 결과.
     *
     * @property now 이 작업의 대상이 생기는 시각
     * @property seed 대상이 되는 신청을 넣는다
     * @property notifications 신청 1 → 2 를 한 번 처리했을 때 남는 알림("수신자 유형")
     * @property deliveries 한 번 처리했을 때 생기는 푸시 발송 작업 수
     * @property recordKinds 한 번 처리했을 때 남는 처리 기록의 종류
     */
    private class Job(
        val name: String,
        val now: Instant,
        val seed: (requesterId: Long, receiverId: Long) -> Long,
        val process: (CoffeeChatReminderCandidate) -> Boolean,
        val notifications: List<String>,
        val deliveries: Int,
        val recordKinds: List<String>,
    ) {
        fun seed(): Long = seed(1, 2)

        fun records(requestId: Long): List<String> = recordKinds.map { "$requestId $it" }
    }

    /** 영구 삭제가 끝나기를 기다렸다가 실행되는 처리 하나. [job] 의 시각과 신청으로 준비한다. */
    private class LateAction(
        val description: String,
        val job: Job,
        val action: (Long) -> Any,
    )

    private fun jobs(): List<Job> =
        listOf(
            Job(
                name = "만료",
                now = NOW,
                seed = { from, to -> fixture.request(requesterId = from, receiverId = to, requestedAt = NOW.minus(WEEK)) },
                process = processor::expire,
                notifications = listOf("1 REQUEST_EXPIRED"),
                deliveries = 1,
                recordKinds = emptyList(),
            ),
            Job(
                name = "무응답 안내",
                now = NOW,
                seed = { from, to -> fixture.request(requesterId = from, receiverId = to, requestedAt = NOW.minus(Duration.ofHours(24))) },
                process = processor::noticeNoResponse,
                notifications = listOf("1 REQUEST_NO_RESPONSE"),
                deliveries = 0,
                recordKinds = listOf("NO_RESPONSE_NOTICE"),
            ),
            Job(
                name = "응답 리마인드",
                now = NOW,
                seed = { from, to -> fixture.request(requesterId = from, receiverId = to, requestedAt = NOW.minus(Duration.ofHours(48))) },
                process = processor::remindResponse,
                notifications = listOf("2 REQUEST_RESPONSE_REMINDER"),
                deliveries = 1,
                recordKinds = listOf("RESPONSE_REMINDER"),
            ),
            Job(
                name = "전날 리마인드",
                now = EVE_AT,
                seed = { from, to ->
                    fixture.request(requesterId = from, receiverId = to, status = "CONFIRMED", requestedAt = NOW)
                },
                process = { processor.remindMeeting(it, CoffeeChatReminderKind.MEETING_EVE) },
                notifications = listOf("1 MEETING_EVE_REMINDER", "2 MEETING_EVE_REMINDER"),
                deliveries = 2,
                recordKinds = listOf("MEETING_EVE"),
            ),
        )

    private fun candidate(
        requestId: Long,
        requesterId: Long,
        receiverId: Long,
    ) = CoffeeChatReminderCandidate(CoffeeChatRequestId(requestId), MemberId(requesterId), MemberId(receiverId))

    /** 만료 작업이 지금 시각에 후보로 읽는 신청 ID. */
    private fun expireCandidateIds(): List<Long> =
        jdbc.queryForList(
            "select coffee_chat_request_id from coffee_chat_requests where status = 'PENDING' and response_due_at <= ? " +
                "order by coffee_chat_request_id",
            Long::class.java,
            fixture.utc(clock.now),
        )

    /** 알림마다 "수신자 유형". */
    private fun notificationTypes(): List<String> =
        jdbc.queryForList(
            "select concat(recipient_member_id, ' ', type) from inbox_notifications order by recipient_member_id, type",
            String::class.java,
        )

    /** 처리 기록마다 "신청ID 종류". */
    private fun reminderKinds(): List<String> =
        jdbc.queryForList(
            "select concat(coffee_chat_request_id, ' ', kind) from coffee_chat_request_reminders order by coffee_chat_request_id, kind",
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
        listOf(
            "inbox_push_delivery_devices",
            "inbox_push_deliveries",
            "coffee_chat_request_reminders",
            "coffee_chat_request_rounds",
            "coffee_chat_requests",
            "inbox_notifications",
            "notification_tokens",
        ).forEach { jdbc.execute("delete from $it") }
        provider.reset()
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
        /** 2026-12-29(화) 12:00 KST. 직접 넣는 신청의 약속 후보는 2027-01-04(월) 19:00, 20:00 KST 다. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private val WEEK: Duration = Duration.ofDays(7)

        /** 2027-01-03(일) 20:00 KST. 월요일 19:00 약속의 전날 리마인드 시각. */
        private val EVE_AT: Instant = Instant.parse("2027-01-03T11:00:00Z")
        private const val MEMBER_COUNT = 9L
        private const val RACE_ROUNDS = 20
        private const val JOB_ROUNDS = 5
        private const val PURGE_ROUNDS = 20
        private const val WORKERS = 4
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        private const val DONE = "DONE"
        private const val NUDGE = "콕 찌르기"
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val MEMBER_GONE = "MEMBER-404-04"
        private const val EXPIRED = "COFFEE_CHAT_REQUEST-409-07"
        private const val ALREADY_NUDGED = "COFFEE_CHAT_REQUEST-409-14"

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
