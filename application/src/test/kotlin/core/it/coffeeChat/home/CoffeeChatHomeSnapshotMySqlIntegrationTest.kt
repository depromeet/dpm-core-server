package core.it.coffeeChat.home

import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.support.InboxNotificationFixtures
import core.application.support.MutableClock
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.REQUEST_GUIDE
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.RESPONSE_NEEDED
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType.UPCOMING_APPOINTMENT
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_2
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_TEAM_3
import core.it.coffeeChat.request.CoffeeChatMyRequestSnapshotMySqlIntegrationTest.HookedPortConfiguration
import core.it.coffeeChat.request.CoffeeChatMyRequestSnapshotMySqlIntegrationTest.QueryHook
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture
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
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 커피챗 홈 요약의 카드 판정 값들이 한 요청 안에서 같은 스냅샷에서 나오는지 실제 MySQL 에서 검증한다.
 *
 * 홈 조회는 예정 건수 → 가까운 약속 → 상대 → 응답할 신청 → 열어두기 → 미읽음 알림을 차례로 읽는다. 그 사이에 다른 연결이
 * 신청을 수락하거나 철회해 커밋해도 카드 유형과 건수와 목록이 어긋나지 않으려면 이 조회들의 트랜잭션이 REPEATABLE READ 여야 한다.
 *
 * 내 커피챗 목록의 스냅샷 테스트와 같은 방법을 쓴다.
 * - 연결 풀의 기본 격리 수준을 READ COMMITTED 로 낮춘다. 낮춘 상태에서 통과하면 홈 조회가 명시한 격리 수준이 실제로 적용된 것이다.
 * - 끼어드는 지점은 저장소 포트를 감싼 [QueryHook] 으로 정한다. 훅은 다른 스레드(다른 연결, 자동 커밋)의 변경이 끝난 뒤 돌아온다.
 *
 * 배너는 이미지 읽기 URL 발급 때문에 이 트랜잭션 밖에서 읽으므로 여기서 다루지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatHomeMySqlIntegrationTestApplication::class, HookedPortConfiguration::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatHomeSnapshotMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatHomeQueryService

    @Autowired lateinit var hook: QueryHook

    @Autowired lateinit var inbox: InboxNotificationPersistencePort

    @Autowired lateinit var transactionManager: PlatformTransactionManager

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
        fixture.deeper(1)
        fixture.deepers.deeper(2, part = "DESIGN", teamId = CURRENT_TEAM_3)
        (3L..5L).forEach { fixture.deeper(it) }
    }

    @AfterEach
    fun clearHook() {
        hook.afterQuery = null
    }

    @Test
    fun `응답할 신청이 조회 도중 수락돼도 카드 유형과 건수와 신청 ID 는 첫 조회의 스냅샷에서 나온다`() {
        val respondable = pending(2, 1, NOW.minusSeconds(100))
        hook.afterQuery = { query ->
            // 예정 건수(0)를 센 뒤: 응답할 신청이 수락돼 확정 약속이 된다.
            // 스냅샷이 아니면 예정도 0, 응답할 신청도 0 이 돼 실제로는 있은 적 없는 안내 카드가 나간다.
            if (query == "countUpcomingAppointments") {
                onAnotherConnection {
                    fixture.changeStatus(respondable, "CONFIRMED", NOW, confirmedStartAt = NOW.plus(Duration.ofHours(1)))
                }
            }
        }

        val home = service.getHome(me)
        hook.afterQuery = null

        assertThat(home.cardType).isEqualTo(RESPONSE_NEEDED)
        assertThat(home.upcomingAppointmentCount).isZero()
        assertThat(home.upcomingAppointments).isEmpty()
        assertThat(home.respondableRequestCount).isEqualTo(1)
        assertThat(home.respondableRequestId).isEqualTo(respondable)
        // 변경은 실제로 커밋됐다. 다음 요청은 새 트랜잭션이라 바뀐 상태를 읽는다.
        val after = service.getHome(me)
        assertThat(after.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(after.upcomingAppointments.single().requestId).isEqualTo(respondable)
        assertThat(after.respondableRequestCount).isZero()
    }

    @Test
    fun `건수와 목록과 상대와 응답할 신청과 열어두기와 미읽음은 조회 도중의 커밋과 무관하게 같은 스냅샷에서 나온다`() {
        val sooner = confirmed(1, 2, NOW.plus(Duration.ofDays(1)))
        val later = confirmed(3, 1, NOW.plus(Duration.ofDays(2)))
        val accepted = pending(4, 1, NOW.minusSeconds(100))
        val withdrawn = pending(5, 1, NOW.minusSeconds(50))
        val serviceConnections = mutableListOf<Session>()
        val otherConnections = mutableListOf<Session>()
        hook.afterQuery = { query ->
            serviceConnections += session()
            when (query) {
                // 예정 건수(2)를 센 뒤: 대기 중이던 신청이 가장 이른 약속으로 확정된다.
                "countUpcomingAppointments" ->
                    onAnotherConnection {
                        otherConnections += session()
                        fixture.changeStatus(accepted, "CONFIRMED", NOW, confirmedStartAt = NOW.plus(Duration.ofHours(1)))
                    }
                // 가까운 약속을 고른 뒤: 고른 약속의 상대 이름과 팀이 바뀐다.
                "findUpcomingAppointments" ->
                    onAnotherConnection {
                        otherConnections += session()
                        jdbc.update("update members set name = '바뀐이름' where member_id = 2")
                        jdbc.update("update member_teams set team_id = ? where member_id = 2", CURRENT_TEAM_2)
                    }
                // 상대를 읽은 뒤: 남은 응답할 신청이 철회되고, 열어두기를 닫고, 새 알림이 온다.
                "findCounterpartsWithTeam" ->
                    onAnotherConnection {
                        otherConnections += session()
                        fixture.changeStatus(withdrawn, "WITHDRAWN", NOW)
                        jdbc.update("update coffee_chat_settings set is_open = false where member_id = 1")
                        unread(recipientId = 1)
                    }
            }
        }

        val home = service.getHome(me)
        hook.afterQuery = null

        // 스냅샷 조회는 같은 연결에서 REPEATABLE READ 로 실행됐고, 변경은 풀 기본값(READ COMMITTED)인 다른 연결이 했다.
        assertThat(serviceConnections).hasSize(4)
        assertThat(serviceConnections.distinct()).hasSize(1)
        assertThat(serviceConnections.first().isolation).isEqualTo("REPEATABLE-READ")
        assertThat(otherConnections.map { it.isolation }).containsOnly("READ-COMMITTED")
        assertThat(otherConnections.map { it.connectionId }).doesNotContain(serviceConnections.first().connectionId)
        // 모든 값이 첫 조회 시점의 것이다.
        assertThat(home.cardType).isEqualTo(UPCOMING_APPOINTMENT)
        assertThat(home.upcomingAppointmentCount).isEqualTo(2)
        assertThat(home.upcomingAppointments.map { it.requestId }).containsExactly(sooner, later)
        assertThat(home.upcomingAppointments.first().counterpart.name).isEqualTo("디퍼2")
        assertThat(home.upcomingAppointments.first().counterpart.teamNumber).isEqualTo(3)
        assertThat(home.respondableRequestCount).isEqualTo(2)
        assertThat(home.respondableRequestId).isNull()
        assertThat(home.isOpen).isTrue()
        assertThat(home.hasUnreadNotification).isFalse()
        // 변경은 실제로 커밋됐다. 다음 요청은 새 트랜잭션이라 바뀐 상태를 읽는다.
        val after = service.getHome(me)
        assertThat(after.upcomingAppointmentCount).isEqualTo(3)
        assertThat(after.upcomingAppointments.map { it.requestId }).containsExactly(accepted, sooner, later)
        assertThat(after.upcomingAppointments[1].counterpart.name).isEqualTo("바뀐이름")
        assertThat(after.upcomingAppointments[1].counterpart.teamNumber).isEqualTo(2)
        assertThat(after.respondableRequestCount).isZero()
        assertThat(after.isOpen).isFalse()
        assertThat(after.hasUnreadNotification).isTrue()
    }

    @Test
    fun `약속이 없는 회원의 열어두기와 응답할 신청도 같은 스냅샷에서 나온다`() {
        hook.afterQuery = { query ->
            // 응답할 신청(0)을 센 뒤: 새 신청이 들어오고 열어두기를 닫는다.
            // 스냅샷이 아니면 열어두기만 바뀐 값으로 읽혀 열기 안내가 나간다.
            if (query == "findRespondableRequests") {
                onAnotherConnection {
                    pending(2, 1, NOW.minusSeconds(10))
                    jdbc.update("update coffee_chat_settings set is_open = false where member_id = 1")
                }
            }
        }

        val home = service.getHome(me)
        hook.afterQuery = null

        assertThat(home.respondableRequestCount).isZero()
        assertThat(home.isOpen).isTrue()
        assertThat(home.cardType).isEqualTo(REQUEST_GUIDE)
        val after = service.getHome(me)
        assertThat(after.respondableRequestCount).isEqualTo(1)
        assertThat(after.isOpen).isFalse()
        assertThat(after.cardType).isEqualTo(RESPONSE_NEEDED)
    }

    /** 지금 스레드가 쓰는 연결과 그 연결의 격리 수준. 서비스의 트랜잭션 안에서 부르면 그 트랜잭션의 연결이다. */
    private fun session(): Session =
        requireNotNull(
            jdbc.queryForObject("select connection_id(), @@transaction_isolation") { row, _ ->
                Session(connectionId = row.getLong(1), isolation = row.getString(2))
            },
        )

    /** 트랜잭션이 없는 다른 스레드에서 실행하고 끝날 때까지 기다린다. 그 스레드의 문장은 풀의 다른 연결에서 커밋된다. */
    private fun onAnotherConnection(action: () -> Unit) {
        CompletableFuture.runAsync(action).get(30, TimeUnit.SECONDS)
    }

    private fun unread(recipientId: Long) {
        TransactionTemplate(transactionManager).executeWithoutResult {
            inbox.insertIfAbsent(
                recipientIds = listOf(MemberId(recipientId)),
                draft = InboxNotificationFixtures.draft(occurredAt = NOW.minusSeconds(10), dedupKey = "home-snapshot:$recipientId"),
                createdAt = NOW,
            )
        }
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
            // 풀의 기본 격리 수준을 낮춰, 홈 조회가 명시한 격리 수준이 없으면 이 테스트가 실패하게 한다.
            registry.add("spring.datasource.hikari.transaction-isolation") { "TRANSACTION_READ_COMMITTED" }
        }
    }
}
