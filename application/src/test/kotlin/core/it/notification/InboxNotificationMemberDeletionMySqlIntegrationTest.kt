package core.it.notification

import core.application.member.application.service.MemberPurgeService
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import core.persistence.member.repository.MemberRepository
import core.persistence.notification.repository.InboxNotificationRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 회원 영구 삭제와 알림 기록이 겹칠 때 삭제된 회원의 알림이 남지 않는지 실제 MySQL 에서 검증한다.
 * 삭제는 운영과 같은 경로(MemberPurgeService: 회원 행 배타 잠금 → 연관 데이터 삭제)를 쓴다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [AttendanceMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
@Import(
    InboxNotificationRepository::class,
    InboxNotificationCommandService::class,
    MemberRepository::class,
    MemberPurgeService::class,
)
class InboxNotificationMemberDeletionMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var inbox: InboxNotificationCommandUseCase

    @Autowired lateinit var purge: MemberPurgeService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    // 출석용 최소 컨텍스트가 요구하는 빈. 이 시나리오에서는 호출하지 않는다.
    @MockitoBean lateinit var memberQueries: core.domain.member.port.inbound.MemberQueryUseCase

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @MockitoBean lateinit var roles: core.domain.authorization.port.inbound.RoleQueryUseCase

    @MockitoBean lateinit var notifications: core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase

    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val kept = MemberId(1)
    private val purged = MemberId(2)
    private val another = MemberId(3)
    private lateinit var tx: TransactionTemplate

    /** 삭제 서비스와 같은 격리 수준으로 여는 바깥 트랜잭션. 삭제를 커밋 전에 붙잡아 두거나 롤백시킬 때 쓴다. */
    private lateinit var deletionTx: TransactionTemplate

    @BeforeEach
    fun fixture() {
        tx = TransactionTemplate(transactionManager)
        deletionTx =
            TransactionTemplate(transactionManager).apply {
                isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
            }
        clock.now = now
        `when`(memberAccessService.getRoleType(MemberId(ACTOR))).thenReturn(RoleType.Master)
        jdbc.execute("delete from inbox_notifications")
        jdbc.execute("delete from members where member_id in (1, 2, 3)")
        (1L..3L).forEach { id ->
            jdbc.update(
                "insert into members (member_id, name, signup_email, email, part, status, created_at, updated_at) " +
                    "values (?, '변경 전', ?, ?, 'SERVER', 'ACTIVE', '2020-01-01', '2020-01-01')",
                id,
                "inbox$id@example.com",
                "inbox$id@example.com",
            )
        }
    }

    @Test
    fun `회원을 영구 삭제하면 그 회원의 알림만 지워지고 다른 회원의 알림은 남는다`() {
        tx.execute {
            inbox.recordAll(listOf(kept, purged), draft(occurredAt = now, dedupKey = "gathering:7:cancelled"))
            inbox.record(purged, draft(occurredAt = now, dedupKey = "coffee-chat:request:31:requested"))
        }

        purge.purge(purged.value, ACTOR)

        assertThat(memberExists(purged)).isFalse()
        assertThat(count(purged)).isZero()
        assertThat(count(kept)).isOne()
    }

    @Test
    fun `영구 삭제가 롤백되면 회원과 알림이 그대로 남는다`() {
        tx.execute { inbox.recordAll(listOf(kept, purged), draft(occurredAt = now, dedupKey = "gathering:7:cancelled")) }

        assertThatThrownBy {
            deletionTx.executeWithoutResult {
                purge.purge(purged.value, ACTOR)
                assertThat(count(purged)).isZero()
                throw IllegalStateException("삭제 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(memberExists(purged)).isTrue()
        assertThat(count(purged)).isOne()
        assertThat(count(kept)).isOne()
    }

    @Test
    fun `삭제가 먼저 끝나면 이후 기록은 삭제된 수신자만 건너뛰고 호출한 트랜잭션은 커밋된다`() {
        purge.purge(purged.value, ACTOR)

        tx.execute { status ->
            changeSource("변경 후")
            inbox.recordAll(listOf(another, purged, kept), draft(occurredAt = now, dedupKey = "gathering:7:cancelled"))
            inbox.record(purged, draft(occurredAt = now, dedupKey = "gathering:7:remind-d1"))
            assertThat(status.isRollbackOnly).isFalse()
        }

        assertThat(sourceName()).isEqualTo("변경 후")
        assertThat(recipients()).containsExactly(kept.value, another.value)
    }

    @Test
    fun `삭제가 회원 행을 잠근 동안 들어온 기록은 삭제 커밋을 기다린 뒤 그 수신자를 건너뛴다`() {
        val deleted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val deletionConnection = AtomicLong()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val deletion =
                executor.submit(
                    Callable {
                        deletionTx.executeWithoutResult {
                            deletionConnection.set(connectionId())
                            purge.purge(purged.value, ACTOR)
                            deleted.countDown()
                            check(release.await(20, TimeUnit.SECONDS)) { "삭제 트랜잭션을 풀어주지 않았습니다" }
                        }
                    },
                )
            assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue()
            val recording =
                executor.submit(
                    Callable {
                        tx.execute { status ->
                            changeSource("변경 후")
                            inbox.recordAll(listOf(kept, purged), draft(occurredAt = now, dedupKey = "gathering:7:cancelled"))
                            status.isRollbackOnly
                        }
                    },
                )

            // 기록은 삭제 중인 회원 행의 공유 잠금을 얻지 못해 삭제가 끝날 때까지 기다린다.
            awaitBlockedBy(deletionConnection.get())
            assertThat(recording.isDone).isFalse()
            release.countDown()
            deletion.get(20, TimeUnit.SECONDS)

            assertThat(recording.get(20, TimeUnit.SECONDS)).isFalse()
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }

        assertThat(memberExists(purged)).isFalse()
        assertThat(sourceName()).isEqualTo("변경 후")
        assertThat(recipients()).containsExactly(kept.value)
    }

    @Test
    fun `기록이 먼저 회원 행을 공유 잠금하면 삭제는 기록 커밋을 기다렸다가 그 알림까지 지운다`() {
        val recorded = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recordingConnection = AtomicLong()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val recording =
                executor.submit(
                    Callable {
                        tx.executeWithoutResult {
                            recordingConnection.set(connectionId())
                            inbox.recordAll(listOf(kept, purged), draft(occurredAt = now, dedupKey = "gathering:7:cancelled"))
                            recorded.countDown()
                            check(release.await(20, TimeUnit.SECONDS)) { "기록 트랜잭션을 풀어주지 않았습니다" }
                        }
                    },
                )
            assertThat(recorded.await(10, TimeUnit.SECONDS)).isTrue()
            val deletion = executor.submit(Callable { purge.purge(purged.value, ACTOR) })

            // 삭제는 회원 행 배타 잠금에서 기록 트랜잭션을 기다린다. 그동안 회원 행은 그대로다.
            awaitBlockedBy(recordingConnection.get())
            assertThat(deletion.isDone).isFalse()
            assertThat(memberExists(purged)).isTrue()
            release.countDown()
            recording.get(20, TimeUnit.SECONDS)

            deletion.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }

        assertThat(memberExists(purged)).isFalse()
        assertThat(count(purged)).isZero()
        assertThat(count(kept)).isOne()
    }

    private fun connectionId(): Long = jdbc.queryForObject("select connection_id()", Long::class.java)!!

    /** [blockingConnectionId] 연결이 쥔 잠금을 다른 트랜잭션이 기다리기 시작할 때까지 기다린다. */
    private fun awaitBlockedBy(blockingConnectionId: Long) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val waiting =
                jdbc.queryForObject(
                    "select count(*) from performance_schema.data_lock_waits w " +
                        "join performance_schema.threads t on t.thread_id = w.blocking_thread_id " +
                        "where t.processlist_id = ?",
                    Long::class.java,
                    blockingConnectionId,
                )!!
            if (waiting > 0) return
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
        }
        error("상대 트랜잭션이 회원 행 잠금을 기다리지 않았습니다")
    }

    private fun changeSource(name: String) {
        jdbc.update("update members set name = ? where member_id = 1", name)
    }

    private fun sourceName(): String? = jdbc.queryForObject("select name from members where member_id = 1", String::class.java)

    private fun memberExists(member: MemberId): Boolean = count("members", "member_id", member) > 0

    private fun count(recipient: MemberId): Long = count("inbox_notifications", "recipient_member_id", recipient)

    private fun count(
        table: String,
        column: String,
        member: MemberId,
    ): Long = jdbc.queryForObject("select count(*) from $table where $column = ?", Long::class.java, member.value)!!

    private fun recipients(): List<Long> {
        val sql = "select recipient_member_id from inbox_notifications order by recipient_member_id"
        return jdbc.queryForList(sql, Long::class.java)
    }

    companion object {
        private const val ACTOR = 99L

        @JvmStatic @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
