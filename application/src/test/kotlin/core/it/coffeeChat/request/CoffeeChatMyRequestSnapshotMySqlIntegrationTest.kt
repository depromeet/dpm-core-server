package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.port.outbound.CoffeeChatMyRequestPersistencePort
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.persistence.coffeeChat.request.repository.CoffeeChatMyRequestRepository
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
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 내 커피챗 목록 조회가 한 요청 안에서 같은 스냅샷을 읽는지 실제 MySQL 에서 검증한다.
 *
 * 조회 서비스는 건수 → 페이지의 신청 ID → 신청 내용 → 상대 표시 정보(신청함은 이어서 찌른 기록)를 차례로 읽는다. 그 사이에 다른 연결이 상태를 바꿔 커밋해도
 * 응답의 건수와 목록이 어긋나지 않으려면 서비스의 트랜잭션이 REPEATABLE READ 여야 한다.
 *
 * - 이 컨텍스트는 연결 풀의 기본 격리 수준을 READ COMMITTED 로 낮춘다. MySQL 의 기본값이 REPEATABLE READ 라서, 낮추지 않으면
 *   서비스가 격리 수준을 명시하지 않아도 통과한다. 낮춘 상태에서 통과하면 서비스가 명시한 격리 수준이 실제로 적용된 것이다.
 * - 조회 사이에 끼어드는 지점은 저장소 포트를 감싼 [QueryHook] 으로 정한다. 서비스가 한 조회를 끝낸 직후 같은 스레드에서 훅이 돌고,
 *   훅은 다른 스레드(다른 연결, 자동 커밋)의 변경이 끝날 때까지 기다린 뒤 돌아온다. 잠을 자거나 시점을 맞추지 않는다.
 * - 서비스의 조회는 잠금 없는 스냅샷 읽기라 다른 연결의 변경을 막지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [
        CoffeeChatMyRequestMySqlIntegrationTestApplication::class,
        CoffeeChatMyRequestSnapshotMySqlIntegrationTest.HookedPortConfiguration::class,
    ],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatMyRequestSnapshotMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatMyRequestQueryService

    @Autowired lateinit var hook: QueryHook

    @Autowired lateinit var clock: MutableClock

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
        (1L..5L).forEach { fixture.deeper(it) }
    }

    @AfterEach
    fun clearHook() {
        hook.afterQuery = null
    }

    @Test
    fun `신청함의 건수와 목록과 내용은 조회 도중 다른 연결이 커밋한 변경과 무관하게 첫 조회의 스냅샷에서 나온다`() {
        val oldest = pending(1, 2, NOW.minusSeconds(300))
        val middle = pending(3, 1, NOW.minusSeconds(200))
        val newest = pending(1, 4, NOW.minusSeconds(100))
        val serviceConnections = mutableListOf<Session>()
        val otherConnections = mutableListOf<Session>()
        var added = 0L
        hook.afterQuery = { query ->
            serviceConnections += session()
            when (query) {
                // 건수를 센 뒤: 목록에 있던 신청 하나가 철회되고 새 신청이 들어온다.
                "countPendingRequests" ->
                    onAnotherConnection {
                        otherConnections += session()
                        fixture.changeStatus(newest, "WITHDRAWN", NOW)
                        added = pending(5, 1, NOW.minusSeconds(50))
                    }
                // 페이지의 신청 ID 를 고른 뒤: 고른 신청 하나가 거절되고 상대의 이름이 바뀐다.
                "findPendingRequests" ->
                    onAnotherConnection {
                        otherConnections += session()
                        fixture.changeStatus(middle, "REJECTED", NOW)
                        jdbc.update("update members set name = '바뀐이름' where member_id = 2")
                    }
            }
        }

        val response = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20)
        hook.afterQuery = null

        // 한 요청의 조회(건수, 신청 ID, 상대 정보)는 같은 연결에서 REPEATABLE READ 로 실행됐고, 변경은 풀 기본값(READ COMMITTED)인 다른 연결이 했다.
        assertThat(serviceConnections).hasSize(3)
        assertThat(serviceConnections.distinct()).hasSize(1)
        assertThat(serviceConnections.first().isolation).isEqualTo("REPEATABLE-READ")
        assertThat(otherConnections.map { it.isolation }).containsExactly("READ-COMMITTED", "READ-COMMITTED")
        assertThat(otherConnections.map { it.connectionId }).doesNotContain(serviceConnections.first().connectionId)
        // 건수와 목록은 같은 스냅샷이다. 고른 신청은 모두 대기 상태로 읽혔고 상대의 이름도 그때 값이다.
        assertThat(response.counts.all).isEqualTo(3)
        assertThat(response.requests.map { it.requestId }).containsExactly(newest, middle, oldest)
        assertThat(response.requests).allSatisfy { assertThat(it.availableActions).isNotEmpty() }
        assertThat(response.requests.last().counterpart.name).isEqualTo("디퍼2")
        // 변경은 실제로 커밋됐다. 다음 요청은 새 트랜잭션이라 바뀐 상태를 읽는다.
        val after = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20)
        assertThat(after.counts.all).isEqualTo(2)
        assertThat(after.requests.map { it.requestId }).containsExactly(added, oldest)
        assertThat(after.requests.last().counterpart.name).isEqualTo("바뀐이름")
    }

    @Test
    fun `신청함의 콕 찌르기도 조회 도중 다른 연결이 찌른 기록을 커밋한 것과 무관하게 첫 조회의 스냅샷에서 나온다`() {
        val request = pending(1, 2, NOW.minus(Duration.ofHours(49)))
        hook.afterQuery = { query ->
            // 상대 표시 정보까지 읽은 뒤(찌른 기록을 읽기 직전): 같은 회원이 다른 기기에서 이 신청을 찔러 기록이 커밋된다.
            if (query == "findCounterparts") onAnotherConnection { fixture.reminder(request, "NUDGE", NOW) }
        }

        val response = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20)
        hook.afterQuery = null

        // 찌른 기록은 실제로 커밋됐다. 응답은 목록을 고른 스냅샷의 판정이고, 다음 요청은 찌른 뒤의 상태를 읽는다.
        assertThat(fixture.reminderCount("coffee_chat_request_id = $request and kind = 'NUDGE'")).isEqualTo(1)
        assertThat(response.requests.single().availableActions)
            .containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        val after = service.getPendingRequests(me, CoffeeChatMyRequestDirectionFilter.ALL, null, 20)
        assertThat(after.requests.single().availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
    }

    @Test
    fun `예정된 약속의 건수와 목록은 조회 도중 다른 신청이 확정돼 커밋돼도 첫 조회의 스냅샷에서 나온다`() {
        val sooner = confirmed(1, 2, NOW.plus(Duration.ofDays(1)))
        val later = confirmed(3, 1, NOW.plus(Duration.ofDays(2)))
        val accepted = pending(4, 1, NOW.minusSeconds(100))
        hook.afterQuery = { query ->
            if (query == "countUpcomingAppointments") {
                // 건수를 센 뒤: 대기 중이던 신청이 가장 이른 약속으로 확정된다.
                onAnotherConnection {
                    fixture.changeStatus(accepted, "CONFIRMED", NOW, confirmedStartAt = NOW.plus(Duration.ofHours(1)))
                }
            }
        }

        val response = service.getUpcomingAppointments(me, null, 20)
        hook.afterQuery = null

        assertThat(response.totalCount).isEqualTo(2)
        assertThat(response.appointments.map { it.requestId }).containsExactly(sooner, later)
        val after = service.getUpcomingAppointments(me, null, 20)
        assertThat(after.totalCount).isEqualTo(3)
        assertThat(after.appointments.map { it.requestId }).containsExactly(accepted, sooner, later)
    }

    /** 지금 스레드가 쓰는 연결과 그 연결의 격리 수준. 서비스의 트랜잭션 안에서 부르면 그 트랜잭션의 연결이다. */
    private fun session(): Session =
        requireNotNull(
            jdbc.queryForObject("select connection_id(), @@transaction_isolation") { row, _ ->
                Session(connectionId = row.getLong(1), isolation = row.getString(2))
            },
        )

    /** 트랜잭션이 없는 다른 스레드에서 실행하고 끝날 때까지 기다린다. 그 스레드의 문장은 풀의 다른 연결에서 자동 커밋된다. */
    private fun onAnotherConnection(action: () -> Unit) {
        CompletableFuture.runAsync(action).get(30, TimeUnit.SECONDS)
    }

    private fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant,
    ): Long = fixture.request(requesterId, receiverId, requestedAt = requestedAt)

    private fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
    ): Long =
        fixture.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = "CONFIRMED",
            requestedAt = startAt.minus(Duration.ofDays(5)),
            statusChangedAt = startAt.minus(Duration.ofDays(4)),
            confirmedStartAt = startAt,
        )

    data class Session(
        val connectionId: Long,
        val isolation: String,
    )

    /** 저장소 포트의 조회가 끝난 직후 실행할 동작. 인자는 끝난 조회의 포트 메서드 이름이다. */
    class QueryHook {
        @Volatile var afterQuery: ((query: String) -> Unit)? = null
    }

    /** 서비스에 주입되는 조회 포트를 실제 저장소 앞에 [QueryHook] 을 둔 것으로 바꾼다. 조회 자체는 실제 저장소가 그대로 실행한다. */
    @TestConfiguration(proxyBeanMethods = false)
    class HookedPortConfiguration {
        @Bean
        fun queryHook(): QueryHook = QueryHook()

        @Bean
        @Primary
        fun hookedCoffeeChatMyRequestPersistencePort(
            repository: CoffeeChatMyRequestRepository,
            hook: QueryHook,
        ): CoffeeChatMyRequestPersistencePort =
            Proxy.newProxyInstance(
                CoffeeChatMyRequestPersistencePort::class.java.classLoader,
                arrayOf(CoffeeChatMyRequestPersistencePort::class.java),
            ) { _, method, arguments ->
                val result =
                    try {
                        method.invoke(repository, *(arguments ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                // 회원 ID 같은 값 클래스를 받는 메서드는 JVM 이름 뒤에 "-해시" 가 붙는다.
                hook.afterQuery?.invoke(method.name.substringBefore('-'))
                result
            } as CoffeeChatMyRequestPersistencePort
    }

    companion object {
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")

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
        fun mysqlProperties(registry: DynamicPropertyRegistry) {
            AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
            // 풀의 기본 격리 수준을 낮춰, 서비스가 명시한 격리 수준이 없으면 이 테스트가 실패하게 한다.
            registry.add("spring.datasource.hikari.transaction-isolation") { "TRANSACTION_READ_COMMITTED" }
        }
    }
}
