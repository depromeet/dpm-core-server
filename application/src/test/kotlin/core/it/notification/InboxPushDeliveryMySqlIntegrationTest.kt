package core.it.notification

import core.application.member.application.service.MemberPurgeService
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.application.notification.push.application.service.InboxNotificationPushCommandService
import core.application.notification.push.application.service.InboxPushAfterCommitDispatcher
import core.application.notification.push.application.service.InboxPushAsyncDispatcher
import core.application.notification.push.application.service.InboxPushDeliveryProcessor
import core.application.notification.push.application.service.InboxPushProcessResult
import core.application.notification.push.application.service.InboxPushReceiptChecker
import core.application.notification.push.application.service.InboxPushRecoveryService
import core.application.support.FakeInboxPushProvider
import core.application.support.FakeInboxPushSendGuard
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushOptions
import core.domain.notification.push.vo.InboxPushPolicy
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import core.persistence.member.repository.MemberRepository
import core.persistence.notification.repository.InboxNotificationRepository
import core.persistence.notification.repository.InboxPushDeliveryRepository
import core.persistence.notification.repository.NotificationRepository
import jakarta.persistence.Column
import jakarta.persistence.Table
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.RepeatedTest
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
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 알림함 푸시의 발송 작업 생성·선점·복구·기기별 결과 기록을 실제 MySQL 에서 검증한다.
 *
 * 두 테이블은 배포 SQL 의 DDL(외래키 포함)로 만든다. 공급자는 가짜라서 실제 Expo 로는 아무것도 나가지 않는다.
 * 커밋 직후의 즉시 시도는 운영처럼 @Async 로 다른 스레드에서 실행하며, 테스트가 실행기를 멈추거나 거부하게 할 수 있다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [AttendanceMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
@Import(
    InboxPushMySqlTestConfig::class,
    InboxNotificationRepository::class,
    InboxNotificationCommandService::class,
    InboxPushDeliveryRepository::class,
    NotificationRepository::class,
    InboxNotificationPushCommandService::class,
    InboxPushAfterCommitDispatcher::class,
    InboxPushAsyncDispatcher::class,
    InboxPushDeliveryProcessor::class,
    InboxPushRecoveryService::class,
    InboxPushReceiptChecker::class,
    MemberRepository::class,
    MemberPurgeService::class,
)
class InboxPushDeliveryMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var pushInbox: InboxNotificationPushCommandUseCase

    @Autowired lateinit var inbox: InboxNotificationCommandUseCase

    @Autowired lateinit var processor: InboxPushDeliveryProcessor

    @Autowired lateinit var recovery: InboxPushRecoveryService

    @Autowired lateinit var receiptChecker: InboxPushReceiptChecker

    @Autowired lateinit var tokens: NotificationPersistencePort

    @Autowired lateinit var deliveryRepository: InboxPushDeliveryRepository

    @Autowired lateinit var provider: FakeInboxPushProvider

    @Autowired lateinit var executor: SwitchableTaskExecutor

    @Autowired lateinit var gatheringGuard: FakeInboxPushSendGuard

    @Autowired lateinit var purge: MemberPurgeService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    // 출석용 최소 컨텍스트가 요구하는 빈. 이 시나리오에서는 호출하지 않는다.
    @MockitoBean lateinit var memberQueries: core.domain.member.port.inbound.MemberQueryUseCase

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @MockitoBean lateinit var roles: core.domain.authorization.port.inbound.RoleQueryUseCase

    @MockitoBean lateinit var notifications: core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase

    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val validUntil = now.plus(Duration.ofHours(6))
    private val me = MemberId(1)
    private val other = MemberId(2)
    private lateinit var tx: TransactionTemplate

    @BeforeEach
    fun fixture() {
        executor.awaitIdle()
        executor.mode = SwitchableTaskExecutor.Mode.RUN
        executor.dropped.set(0)
        provider.reset()
        gatheringGuard.sendable = true
        gatheringGuard.failure = null
        gatheringGuard.beforeCheck = null
        tx = TransactionTemplate(transactionManager)
        clock.now = now
        `when`(memberAccessService.getRoleType(MemberId(ACTOR))).thenReturn(RoleType.Master)
        jdbc.execute("delete from inbox_push_delivery_devices")
        jdbc.execute("delete from inbox_push_deliveries")
        jdbc.execute("delete from inbox_notifications")
        jdbc.execute("delete from notification_tokens")
        jdbc.execute("delete from members where member_id in (1, 2, 3)")
        (1L..3L).forEach { id ->
            jdbc.update(
                "insert into members (member_id, name, signup_email, email, part, status, created_at, updated_at) " +
                    "values (?, '변경 전', ?, ?, 'SERVER', 'ACTIVE', '2020-01-01', '2020-01-01')",
                id,
                "push$id@example.com",
                "push$id@example.com",
            )
        }
    }

    @Test
    fun `두 테이블은 배포 DDL 의 외래키로 알림 행과 발송 작업에 묶여 있다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.TABLE_NAME, rc.CONSTRAINT_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('inbox_push_deliveries', 'inbox_push_delivery_devices') order by rc.TABLE_NAME",
            ).map { row -> listOf("TABLE_NAME", "CONSTRAINT_NAME", "REFERENCED_TABLE_NAME", "DELETE_RULE").map { row[it].toString() } }

        assertThat(foreignKeys).containsExactly(
            listOf("inbox_push_deliveries", "fk_inbox_push_deliveries_notification", "inbox_notifications", "CASCADE"),
            listOf("inbox_push_delivery_devices", "fk_inbox_push_delivery_devices_delivery", "inbox_push_deliveries", "CASCADE"),
        )
    }

    @Test
    fun `배포 SQL 의 컬럼은 엔티티 선언과 이름, 타입, NULL 허용 여부가 같다`() {
        val expected =
            // application 모듈은 엔티티를 컴파일 시점에 참조하지 않으므로 실행 시점에 이름으로 읽는다.
            listOf("InboxPushDeliveryEntity", "InboxPushDeliveryDeviceEntity").flatMap { name ->
                val entity = Class.forName("core.entity.notification.$name")
                val table = entity.getAnnotation(Table::class.java).name
                entity.declaredFields.mapNotNull { field ->
                    val column = field.getAnnotation(Column::class.java) ?: return@mapNotNull null
                    val type =
                        when (field.type) {
                            java.lang.Long.TYPE, java.lang.Long::class.java -> "bigint"
                            Integer.TYPE, Integer::class.java -> "int"
                            String::class.java -> "varchar(${column.length})"
                            Instant::class.java -> "datetime(6)"
                            else -> error("예상하지 못한 필드 타입: ${field.type}")
                        }
                    listOf(table, column.name, type, if (column.nullable) "YES" else "NO")
                }
            }

        val actual =
            jdbc.queryForList(
                "select TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE from information_schema.COLUMNS " +
                    "where TABLE_SCHEMA = database() and TABLE_NAME in ('inbox_push_deliveries', 'inbox_push_delivery_devices')",
            ).map { row -> listOf("TABLE_NAME", "COLUMN_NAME", "COLUMN_TYPE", "IS_NULLABLE").map { row[it].toString() } }

        assertThat(expected).hasSize(22)
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected)
    }

    @Test
    fun `배포 SQL 을 두 번 더 적용해도 실패하지 않고 구조와 데이터가 그대로다`() {
        register(me, "token-a")
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        val structureBefore = structure()
        val deliveriesBefore = deliveries()
        val devicesBefore = devices()

        repeat(2) { InboxPushMySqlSchema.applyWholeFile(jdbc) }

        assertThat(structure()).isEqualTo(structureBefore)
        assertThat(deliveries()).isEqualTo(deliveriesBefore).hasSize(1)
        assertThat(devices()).isEqualTo(devicesBefore).hasSize(1)
        assertThat(structureBefore.filter { it.startsWith("index:") }).containsExactlyInAnyOrder(
            "index:inbox_push_deliveries.PRIMARY(inbox_push_delivery_id) unique=true",
            "index:inbox_push_deliveries.idx_inbox_push_deliveries_status_next_attempt(status,next_attempt_at) unique=false",
            "index:inbox_push_deliveries.uk_inbox_push_deliveries_notification(inbox_notification_id) unique=true",
            "index:inbox_push_delivery_devices.PRIMARY(inbox_push_delivery_device_id) unique=true",
            "index:inbox_push_delivery_devices.idx_inbox_push_delivery_devices_status_receipt(status,receipt_check_after) unique=false",
            "index:inbox_push_delivery_devices.uk_inbox_push_delivery_devices_delivery_token(inbox_push_delivery_id,device_token_hash) unique=true",
        )
    }

    @Test
    fun `푸시와 함께 기록하면 커밋 뒤에 한 번 보내고 기기별 티켓을 남기며 전송 중에는 트랜잭션과 행 잠금을 쥐지 않는다`() {
        register(me, "token-a")
        register(me, "token-b")
        val duringSend = AtomicReference<Pair<Boolean, Int>>()
        provider.duringSend = {
            // 다른 연결에서 발송 작업 행을 바로 잠글 수 있어야 한다. 전송 중에 선점 트랜잭션이 열려 있으면 NOWAIT 가 실패한다.
            val locked =
                jdbc.queryForList("select inbox_push_delivery_id from inbox_push_deliveries for update nowait").size
            duringSend.set(TransactionSynchronizationManager.isActualTransactionActive() to locked)
        }

        tx.executeWithoutResult {
            pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
            // 커밋 전에는 전송을 시작하지 않는다.
            assertThat(provider.sendRequests).isEmpty()
        }
        executor.awaitIdle()

        assertThat(duringSend.get()).isEqualTo(false to 1)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("token-a", "token-b")
        val delivery = deliveries().single()
        assertThat(delivery["status"]).isEqualTo("COMPLETED")
        assertThat(delivery["attempt_count"]).isEqualTo(1)
        assertThat(delivery["claim_token"]).isNull()
        assertThat(devices()).hasSize(2).allSatisfy { device ->
            assertThat(device["status"]).isEqualTo("TICKETED")
            assertThat(device["attempt_count"]).isEqualTo(1)
            assertThat(device["ticket_id"].toString()).startsWith("ticket-token-")
        }
        // 기기는 토큰 해시로만 남기고 토큰 원문은 저장하지 않는다.
        assertThat(devices().map { it["device_token_hash"] })
            .containsExactlyInAnyOrder(InboxPushDeviceToken.hash("token-a"), InboxPushDeviceToken.hash("token-b"))
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `원본 변경이 롤백되면 알림도 발송 작업도 남지 않고 보내지 않는다`() {
        register(me, "token-a")

        assertThatThrownBy {
            tx.executeWithoutResult {
                pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
                assertThat(deliveries()).hasSize(1)
                throw IllegalStateException("원본 처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)
        executor.awaitIdle()

        assertThat(count("inbox_notifications")).isZero()
        assertThat(deliveries()).isEmpty()
        assertThat(provider.sendRequests).isEmpty()
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `트랜잭션 밖에서 호출하면 실패하고 아무것도 저장하지 않는다`() {
        assertThatThrownBy {
            pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
        }.isInstanceOf(IllegalTransactionStateException::class.java)

        assertThat(count("inbox_notifications")).isZero()
        assertThat(deliveries()).isEmpty()
    }

    @Test
    fun `커밋 직후 서버가 중단돼 즉시 시도가 실행되지 못해도 복구 주기가 한 번만 보낸다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP

        record(me, "coffee-chat:request:31:requested")

        assertThat(executor.dropped.get()).isEqualTo(1)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries().single()["status"]).isEqualTo("PENDING")

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sentTokens).containsExactly("token-a")
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(devices().single()["status"]).isEqualTo("TICKETED")
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `실행기가 즉시 시도를 받지 못해도 호출한 트랜잭션은 커밋되고 복구 주기가 보낸다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.REJECT

        tx.executeWithoutResult {
            jdbc.update("update members set name = '변경 후' where member_id = 1")
            pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
        }

        assertThat(jdbc.queryForObject("select name from members where member_id = 1", String::class.java)).isEqualTo("변경 후")
        assertThat(provider.sendRequests).isEmpty()
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sentTokens).containsExactly("token-a")
    }

    @Test
    fun `같은 사건을 다시 기록해도 발송 작업은 알림마다 하나이고 이미 보낸 기기에 다시 보내지 않는다`() {
        register(me, "token-a")
        register(other, "token-o")

        tx.executeWithoutResult {
            pushInbox.recordAllWithPush(listOf(me, other), pushDraft("gathering:7:cancelled"), InboxPushOptions.immediate(validUntil))
        }
        executor.awaitIdle()
        tx.executeWithoutResult {
            pushInbox.recordAllWithPush(
                listOf(other, me, MemberId(3)),
                pushDraft("gathering:7:cancelled"),
                InboxPushOptions.immediate(validUntil.plusSeconds(60)),
            )
        }
        executor.awaitIdle()
        recovery.processDue()

        assertThat(count("inbox_notifications")).isEqualTo(3)
        assertThat(deliveries()).hasSize(3)
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("token-a", "token-o")
        // 먼저 만든 작업의 유효 시간은 다시 기록해도 바뀌지 않는다.
        assertThat(jdbc.queryForObject("select count(distinct valid_until) from inbox_push_deliveries", Long::class.java)).isEqualTo(2)
        assertThat(jdbc.queryForObject("select count(distinct inbox_notification_id) from inbox_push_deliveries", Long::class.java)).isEqualTo(3)
    }

    @Test
    fun `같은 사건을 동시에 기록해도 발송 작업은 하나만 생기고 한 번만 보낸다`() {
        register(me, "token-a")
        val workers = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(workers)
        try {
            val futures =
                (1..workers).map {
                    pool.submit(
                        Callable {
                            start.await()
                            tx.executeWithoutResult {
                                pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(validUntil))
                            }
                        },
                    )
                }
            start.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        executor.awaitIdle()
        recovery.processDue()

        assertThat(count("inbox_notifications")).isEqualTo(1)
        assertThat(deliveries()).hasSize(1)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(devices().single()["attempt_count"]).isEqualTo(1)
    }

    @Test
    fun `여러 실행자가 같은 작업을 동시에 처리해도 하나만 선점해 한 번만 보낸다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val id = deliveryId()
        val workers = 12
        val start = CountDownLatch(1)
        // 선점한 실행자가 전송 중인 동안 나머지가 모두 선점을 시도하게 한다.
        val othersDone = CountDownLatch(workers - 1)
        provider.duringSend = { othersDone.await(20, TimeUnit.SECONDS) }
        val pool = Executors.newFixedThreadPool(workers)
        val results =
            try {
                val futures =
                    (1..workers).map {
                        pool.submit(
                            Callable {
                                start.await()
                                processor.process(id).also { result ->
                                    if (result == InboxPushProcessResult.NOT_CLAIMED) othersDone.countDown()
                                }
                            },
                        )
                    }
                start.countDown()
                futures.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertThat(results.filter { it == InboxPushProcessResult.SENT }).hasSize(1)
        assertThat(results.filter { it == InboxPushProcessResult.NOT_CLAIMED }).hasSize(workers - 1)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries().single()["attempt_count"]).isEqualTo(1)
        assertThat(devices().single()["attempt_count"]).isEqualTo(1)
    }

    @Test
    fun `서로 다른 작업을 여러 실행자가 동시에 처리해도 교착 없이 모두 한 번씩 보낸다`() {
        val members = listOf(me, other, MemberId(3))
        members.forEach { member -> (1..3).forEach { register(member, "token-${member.value}-$it") } }
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        (1..20).forEach { round ->
            tx.executeWithoutResult {
                pushInbox.recordAllWithPush(members, pushDraft("gathering:$round:cancelled"), InboxPushOptions.immediate(validUntil))
            }
        }
        val ids = jdbc.queryForList("select inbox_push_delivery_id from inbox_push_deliveries", Long::class.java).map(::InboxPushDeliveryId)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(12)
        val results =
            try {
                // 처리 중 교착이 나면 process 가 예외를 던져 여기서 실패한다.
                val futures =
                    ids.map { id ->
                        pool.submit(
                            Callable {
                                start.await()
                                processor.process(id)
                            },
                        )
                    }
                start.countDown()
                futures.map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertThat(results).hasSize(60).containsOnly(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests).hasSize(60)
        assertThat(devices()).hasSize(180).allSatisfy { assertThat(it["status"]).isEqualTo("TICKETED") }
    }

    @Test
    fun `즉시 시도와 여러 복구 주기가 겹쳐도 작업마다 한 번만 보낸다`() {
        val members = listOf(me, other, MemberId(3))
        members.forEach { register(it, "token-${it.value}") }
        val dedupKeys = (1..5).map { "gathering:$it:cancelled" }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val recoveries =
                (1..4).map {
                    pool.submit(
                        Callable {
                            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                            while (System.nanoTime() < deadline) recovery.processDue()
                        },
                    )
                }
            dedupKeys.forEach { key ->
                tx.executeWithoutResult {
                    pushInbox.recordAllWithPush(members, pushDraft(key), InboxPushOptions.immediate(validUntil))
                }
            }
            recoveries.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        executor.awaitIdle()
        recovery.processDue()

        assertThat(deliveries()).hasSize(15).allSatisfy { assertThat(it["status"]).isEqualTo("COMPLETED") }
        assertThat(deliveries()).allSatisfy { assertThat(it["attempt_count"]).isEqualTo(1) }
        assertThat(provider.sendRequests).hasSize(15)
        assertThat(provider.sentTokens.groupingBy { it }.eachCount()).isEqualTo(members.associate { "token-${it.value}" to 5 })
        assertThat(devices()).hasSize(15).allSatisfy { assertThat(it["attempt_count"]).isEqualTo(1) }
    }

    @Test
    fun `일부 기기만 실패하면 기기별로 결과를 남기고 무효 토큰은 그 기기만 지우며 재시도는 실패한 기기에만 한다`() {
        listOf("ok", "gone", "limited").forEach { register(me, it) }
        register(other, "gone")
        register(other, "other-device")
        // gone 은 다른 회원에게도 등록돼 있어 처음부터 대상이 아니다. 무효 판정을 받을 기기는 따로 둔다.
        register(me, "dead")
        provider.tickets["dead"] = InboxPushTicket.DeviceNotRegistered
        provider.tickets["limited"] = InboxPushTicket.Throttled("MessageRateExceeded")

        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()

        assertThat(provider.sentTokens).containsExactlyInAnyOrder("ok", "limited", "dead")
        assertThat(deviceStatus("ok")).isEqualTo("TICKETED")
        assertThat(deviceStatus("dead")).isEqualTo("TOKEN_INVALID")
        assertThat(deviceStatus("limited")).isEqualTo("RETRY_WAITING")
        assertThat(device("limited")["error_code"]).isEqualTo("MessageRateExceeded")
        assertThat(tokens.findByMemberId(me).map { it.token }).containsExactlyInAnyOrder("ok", "gone", "limited")
        assertThat(tokens.findByMemberId(other).map { it.token }).containsExactlyInAnyOrder("gone", "other-device")
        val waiting = deliveries().single()
        assertThat(waiting["status"]).isEqualTo("PENDING")
        assertThat(waiting["next_attempt_at"].toString()).startsWith("2026-12-29T03:01")

        // 재시도 시각 전에는 다시 보내지 않는다.
        assertThat(recovery.processDue()).isZero()
        provider.tickets.clear()
        clock.now = now.plus(Duration.ofMinutes(1))
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(2)
        assertThat(provider.sendRequests[1].map { it.token }).containsExactly("limited")
        assertThat(deviceStatus("limited")).isEqualTo("TICKETED")
        assertThat(device("limited")["attempt_count"]).isEqualTo(2)
        assertThat(device("ok")["attempt_count"]).isEqualTo(1)
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(deliveries().single()["attempt_count"]).isEqualTo(2)
    }

    @Test
    fun `응답을 받지 못하면 접수 불명으로 남기고 시간이 지나도 자동으로 다시 보내지 않는다`() {
        register(me, "token-a")
        provider.sendResult = InboxPushSendResult.Uncertain("RESPONSE_LOST")

        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()

        assertThat(deviceStatus("token-a")).isEqualTo("UNCERTAIN")
        assertThat(device("token-a")["error_code"]).isEqualTo("RESPONSE_LOST")
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")

        provider.sendResult = null
        clock.now = now.plus(Duration.ofHours(1))
        assertThat(recovery.processDue()).isZero()
        // 같은 사건을 다시 기록해도 마찬가지다.
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deviceStatus("token-a")).isEqualTo("UNCERTAIN")
    }

    @Test
    fun `전송 중에 서버가 중단되면 선점이 만료된 뒤 접수 불명으로 정리하고 다시 보내지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val id = deliveryId()
        // 요청을 받은 직후 프로세스가 죽은 상황. 결과 기록 단계가 실행되지 않는다.
        provider.duringSend = { throw ProcessKilled() }

        assertThatThrownBy { processor.process(id) }.isInstanceOf(ProcessKilled::class.java)

        assertThat(deliveries().single()["status"]).isEqualTo("PROCESSING")
        assertThat(deviceStatus("token-a")).isEqualTo("SENDING")
        provider.duringSend = null

        // 선점이 살아 있는 동안에는 다른 실행자가 이어받지 않는다.
        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE).minusMillis(1)
        assertThat(recovery.processDue()).isZero()

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deviceStatus("token-a")).isEqualTo("UNCERTAIN")
        assertThat(device("token-a")["error_code"]).isEqualTo("INTERRUPTED")
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `선점이 만료돼 다른 실행자가 이어받은 뒤 늦게 도착한 결과는 기록하지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val id = deliveryId()
        provider.duringSend = {
            provider.duringSend = null
            clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
            recovery.processDue()
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deviceStatus("token-a")).isEqualTo("UNCERTAIN")
        assertThat(device("token-a")["ticket_id"]).isNull()
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `공급자가 요청을 받지 못하면 간격을 두고 다시 보내고 유효 시간을 넘기면 그만둔다`() {
        register(me, "token-a")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        val shortValidUntil = now.plus(Duration.ofMinutes(3))

        tx.executeWithoutResult {
            pushInbox.recordWithPush(me, pushDraft("coffee-chat:request:31:requested"), InboxPushOptions.immediate(shortValidUntil))
        }
        executor.awaitIdle()

        assertThat(deviceStatus("token-a")).isEqualTo("RETRY_WAITING")
        assertThat(device("token-a")["error_code"]).isEqualTo("HTTP_503")
        assertThat(deliveries().single()["status"]).isEqualTo("PENDING")

        // 1분 뒤 두 번째 시도도 실패한다. 다음 재시도(2분 뒤)는 유효 시간과 같아 더 시도하지 않는다.
        clock.now = now.plus(Duration.ofMinutes(1))
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(2)
        assertThat(deliveries().single()["status"]).isEqualTo("EXPIRED")
        assertThat(deviceStatus("token-a")).isEqualTo("EXPIRED")
        assertThat(device("token-a")["attempt_count"]).isEqualTo(2)
        clock.now = now.plus(Duration.ofHours(1))
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).hasSize(2)
    }

    @Test
    fun `유효 시간이 지나도록 처리되지 못한 작업은 보내지 않고 종료한다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")

        clock.now = validUntil
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries().single()["status"]).isEqualTo("EXPIRED")
        assertThat(devices()).isEmpty()
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `예약 발송은 커밋 직후에 보내지 않고 예약 시각이 되면 같은 경로로 보낸다`() {
        register(me, "token-a")
        val sendAt = now.plus(Duration.ofMinutes(30))

        tx.executeWithoutResult {
            pushInbox.recordWithPush(
                me,
                pushDraft("coffee-chat:request:31:remind", TestInboxNotificationType.COFFEE_CHAT_REMINDER),
                InboxPushOptions.scheduled(sendAt = sendAt, validUntil = validUntil),
            )
        }
        executor.awaitIdle()

        assertThat(provider.sendRequests).isEmpty()
        clock.now = sendAt.minusMillis(1)
        assertThat(recovery.processDue()).isZero()

        clock.now = sendAt
        assertThat(recovery.processDue()).isEqualTo(1)

        val message = provider.sendRequests.single().single()
        assertThat(message.token).isEqualTo("token-a")
        assertThat(message.expiresAt).isEqualTo(validUntil)
        assertThat(message.data).containsEntry("type", "COFFEE_CHAT_REMINDER").containsEntry("area", "COFFEE_CHAT")
        assertThat(message.data["inboxNotificationId"])
            .isEqualTo(jdbc.queryForObject("select inbox_notification_id from inbox_notifications", Long::class.java))
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `기록 뒤 발송 전에 기기 주인이 바뀌면 그 기기에는 보내지 않는다`() {
        register(me, "token-a")
        register(me, "token-b")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        // 같은 기기로 다른 회원이 로그인하면 이전 회원의 토큰 행이 지워진다.
        tx.executeWithoutResult {
            tokens.deleteByTokenExceptMember("token-a", other)
            tokens.save(NotificationToken.create(other, "token-a"))
        }

        recovery.processDue()

        assertThat(provider.sentTokens).containsExactly("token-b")
        assertThat(devices().map { it["device_token_hash"] }).containsExactly(InboxPushDeviceToken.hash("token-b"))
    }

    @Test
    fun `발송 직전 재검사에서 원본이 유효하지 않으면 보내지 않고 취소로 종료한다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        tx.executeWithoutResult {
            pushInbox.recordWithPush(
                me,
                pushDraft("gathering:7:invited", TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING", targetId = 7),
                InboxPushOptions.immediate(validUntil),
            )
        }
        gatheringGuard.sendable = false

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).isEmpty()
        assertThat(deliveries().single()["status"]).isEqualTo("CANCELLED")
        assertThat(gatheringGuard.calls.last().first).isEqualTo(me)
        assertThat(gatheringGuard.calls.last().second.id).isEqualTo(7L)
        gatheringGuard.sendable = true
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `푸시를 요청하지 않은 기록에는 발송 작업이 생기지 않는다`() {
        register(me, "token-a")

        tx.executeWithoutResult { inbox.record(me, draft(occurredAt = now, dedupKey = "coffee-chat:request:31:requested")) }
        executor.awaitIdle()

        assertThat(count("inbox_notifications")).isEqualTo(1)
        assertThat(deliveries()).isEmpty()
        assertThat(recovery.processDue()).isZero()
        assertThat(provider.sendRequests).isEmpty()
    }

    @Test
    fun `영수증은 접수 15분 뒤에 확인해 기기별로 남기고 무효 기기의 토큰만 지우며 푸시를 다시 보내지 않는다`() {
        listOf("ok", "gone", "failed", "pending").forEach { register(me, it) }
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        provider.receipts["ticket-ok"] = InboxPushReceipt.Accepted
        provider.receipts["ticket-gone"] = InboxPushReceipt.DeviceNotRegistered
        provider.receipts["ticket-failed"] = InboxPushReceipt.Failed("MessageRateExceeded")

        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY).minusMillis(1)
        assertThat(receiptChecker.checkDue()).isZero()
        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
        assertThat(receiptChecker.checkDue()).isEqualTo(4)

        assertThat(provider.receiptRequests.single()).containsExactlyInAnyOrder("ticket-ok", "ticket-gone", "ticket-failed", "ticket-pending")
        assertThat(deviceStatus("ok")).isEqualTo("PROVIDER_ACCEPTED")
        assertThat(deviceStatus("gone")).isEqualTo("TOKEN_INVALID")
        assertThat(deviceStatus("failed")).isEqualTo("PROVIDER_REJECTED")
        assertThat(device("failed")["error_code"]).isEqualTo("MessageRateExceeded")
        assertThat(deviceStatus("pending")).isEqualTo("TICKETED")
        assertThat(tokens.findByMemberId(me).map { it.token }).containsExactlyInAnyOrder("ok", "failed", "pending")
        assertThat(provider.sendRequests).hasSize(1)

        // 아직 없는 영수증은 다음 확인 시각에 다시 조회하고, 보관 기간이 지나면 그만둔다.
        assertThat(receiptChecker.checkDue()).isZero()
        clock.now = clock.now.plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        assertThat(receiptChecker.checkDue()).isEqualTo(1)
        assertThat(provider.receiptRequests.last()).containsExactly("ticket-pending")
        assertThat(deviceStatus("pending")).isEqualTo("TICKETED")
        clock.now = now.plus(InboxPushPolicy.RECEIPT_RETENTION).plus(InboxPushPolicy.RECEIPT_RETRY_INTERVAL)
        assertThat(receiptChecker.checkDue()).isEqualTo(1)
        assertThat(deviceStatus("pending")).isEqualTo("RECEIPT_MISSING")
        assertThat(receiptChecker.checkDue()).isZero()
        assertThat(provider.sendRequests).hasSize(1)
    }

    // 잡는 트랜잭션이 인덱스 틈까지 잠그면 동시에 잡는 쪽끼리 교착이 나는데, 한 번 실행으로는 드물게 지나간다.
    @RepeatedTest(10)
    fun `영수증 확인이 동시에 실행돼도 교착 없이 같은 티켓을 한 번만 조회한다`() {
        (1..6).forEach { register(me, "device-$it") }
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
        val workers = 6
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(workers)
        val checked =
            try {
                val futures =
                    (1..workers).map {
                        pool.submit(
                            Callable {
                                start.await()
                                receiptChecker.checkDue()
                            },
                        )
                    }
                start.countDown()
                futures.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
                // 실패한 반복의 확인이 다음 반복의 데이터에 섞이지 않게 끝날 때까지 기다린다.
                check(pool.awaitTermination(30, TimeUnit.SECONDS)) { "receipt checkers did not finish" }
            }

        assertThat(checked.sum()).isEqualTo(6)
        assertThat(provider.receiptRequests.flatten()).hasSize(6).doesNotHaveDuplicates()
    }

    @Test
    fun `회원을 영구 삭제하면 그 회원의 발송 작업과 기기별 행만 지워지고 다른 회원의 것은 남는다`() {
        register(me, "token-a")
        register(other, "token-o1")
        register(other, "token-o2")
        tx.executeWithoutResult {
            pushInbox.recordAllWithPush(listOf(me, other), pushDraft("gathering:7:cancelled"), InboxPushOptions.immediate(validUntil))
        }
        record(other, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        // 아직 처리되지 않은 예약 작업도 함께 지워져야 한다.
        tx.executeWithoutResult {
            pushInbox.recordAllWithPush(
                listOf(me, other),
                pushDraft("gathering:7:remind-d1"),
                InboxPushOptions.scheduled(sendAt = now.plus(Duration.ofHours(1)), validUntil = validUntil),
            )
        }
        assertThat(deliveriesOf(other)).isEqualTo(3)
        assertThat(devicesOf(other)).isEqualTo(4)

        purge.purge(other.value, ACTOR)

        assertThat(count("members where member_id = 2")).isZero()
        assertThat(deliveriesOf(other)).isZero()
        assertThat(devicesOf(other)).isZero()
        assertThat(count("inbox_push_deliveries")).isEqualTo(2)
        assertThat(count("inbox_push_delivery_devices")).isEqualTo(1)
        assertThat(deliveriesOf(me)).isEqualTo(2)
        assertThat(devicesOf(me)).isEqualTo(1)
        // 남은 회원의 예약 작업은 그대로 처리된다.
        clock.now = now.plus(Duration.ofHours(1))
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sendRequests.last().map { it.token }).containsExactly("token-a")
    }

    @Test
    fun `전송 중에 회원이 영구 삭제되면 늦게 도착한 결과를 남기지 않고 고아 행도 생기지 않는다`() {
        register(me, "token-a")
        register(other, "token-o")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(other, "coffee-chat:request:31:requested")
        record(me, "coffee-chat:request:32:requested")
        val id = InboxPushDeliveryId(deliveryIdOf(other))
        provider.duringSend = {
            provider.duringSend = null
            purge.purge(other.value, ACTOR)
        }

        val result = processor.process(id)

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(count("inbox_push_deliveries")).isEqualTo(1)
        assertThat(count("inbox_push_delivery_devices")).isZero()
        assertThat(deliveriesOf(me)).isEqualTo(1)
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sendRequests.last().map { it.token }).containsExactly("token-a")
    }

    @Test
    fun `기기가 한 요청 한도를 넘으면 첫 묶음의 응답을 기다리는 동안 주인이 바뀐 둘째 묶음 기기에는 보내지 않는다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val later = AtomicReference<String>()
        val devicesDuringFirstRequest = AtomicReference<List<String>>()
        provider.duringSend = {
            provider.duringSend = null
            // 요청 중으로 남은 것은 첫 묶음뿐이다. 둘째 묶음의 기기는 아직 행이 없다.
            devicesDuringFirstRequest.set(devices().map { it["status"].toString() })
            val notRequested = all.single { it !in provider.sentTokens }
            later.set(notRequested)
            // 전송 중에는 잠금을 쥐지 않으므로 그 기기로 다른 회원이 바로 로그인할 수 있다.
            tx.executeWithoutResult {
                tokens.deleteByTokenExceptMember(notRequested, other)
                tokens.save(NotificationToken.create(other, notRequested))
            }
        }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(devicesDuringFirstRequest.get()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).containsOnly("SENDING")
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(provider.sentTokens).doesNotContain(later.get())
        assertThat(devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).allSatisfy { assertThat(it["status"]).isEqualTo("TICKETED") }
        assertThat(devices().map { it["device_token_hash"] }).doesNotContain(InboxPushDeviceToken.hash(later.get()))
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `기기가 한 요청 한도를 넘어도 모두 유효하면 묶음마다 결과를 남기며 기기마다 한 번씩만 보낸다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val statusesAtSecondRequest = AtomicReference<Map<String, Int>>()
        provider.duringSend = {
            if (provider.sendRequests.size == 2) {
                statusesAtSecondRequest.set(devices().groupingBy { it["status"].toString() }.eachCount())
            }
        }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        // 둘째 요청을 보낼 때 첫 묶음의 결과는 이미 커밋돼 있다.
        assertThat(statusesAtSecondRequest.get()).isEqualTo(mapOf("TICKETED" to InboxPushPolicy.SEND_BATCH_SIZE, "SENDING" to 1))
        assertThat(devices()).hasSize(all.size).allSatisfy { assertThat(it["status"]).isEqualTo("TICKETED") }
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(deliveries().single()["attempt_count"]).isEqualTo(1)
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 유효 시간이 지나면 둘째 묶음은 보내지 않고 만료로 끝낸다`() {
        registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        provider.duringSend = { clock.now = validUntil }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).allSatisfy { assertThat(it["status"]).isEqualTo("TICKETED") }
        assertThat(deliveries().single()["status"]).isEqualTo("EXPIRED")
        assertThat(deliveries().single()["claim_token"]).isNull()
    }

    @Test
    fun `첫 묶음의 응답을 기다리는 동안 선점을 잃으면 둘째 묶음은 보내지 않고 이어받은 실행자가 남은 기기에만 보낸다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        provider.duringSend = {
            provider.duringSend = null
            clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
            recovery.processDue()
        }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        val statuses = devices().groupingBy { it["status"].toString() }.eachCount()
        assertThat(statuses).isEqualTo(mapOf("UNCERTAIN" to InboxPushPolicy.SEND_BATCH_SIZE, "TICKETED" to 1))
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `첫 묶음을 보내다 서버가 중단되면 복구가 그 묶음만 접수 불명으로 두고 아직 요청하지 않은 기기에 보낸다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        provider.duringSend = {
            provider.duringSend = null
            throw ProcessKilled()
        }

        assertThatThrownBy { processor.process(deliveryId()) }.isInstanceOf(ProcessKilled::class.java)

        assertThat(deliveries().single()["status"]).isEqualTo("PROCESSING")
        assertThat(devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).allSatisfy { assertThat(it["status"]).isEqualTo("SENDING") }

        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE)
        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        val interrupted = devices().filter { it["status"] == "UNCERTAIN" }
        assertThat(interrupted).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).allSatisfy { assertThat(it["error_code"]).isEqualTo("INTERRUPTED") }
        assertThat(devices().count { it["status"] == "TICKETED" }).isEqualTo(1)
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `탈퇴했거나 삭제 처리된 수신자의 작업은 토큰이 남아 있어도 보내지 않고 취소로 끝낸다`() {
        val third = MemberId(3)
        register(me, "token-withdrawn")
        register(other, "token-deleted")
        register(third, "token-active")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        tx.executeWithoutResult {
            pushInbox.recordAllWithPush(
                listOf(me, other, third),
                pushDraft("coffee-chat:request:31:requested"),
                InboxPushOptions.immediate(validUntil),
            )
        }
        // 탈퇴는 회원 행에 표시만 하고 푸시 토큰은 지우지 않는다.
        jdbc.update("update members set status = 'WITHDRAWN', deleted_at = '2026-12-29 02:00:00' where member_id = ?", me.value)
        jdbc.update("update members set deleted_at = '2026-12-29 02:00:00' where member_id = ?", other.value)

        assertThat(recovery.processDue()).isEqualTo(3)

        assertThat(provider.sentTokens).containsExactly("token-active")
        assertThat(deliveryStatusOf(me)).isEqualTo("CANCELLED")
        assertThat(deliveryStatusOf(other)).isEqualTo("CANCELLED")
        assertThat(deliveryStatusOf(third)).isEqualTo("COMPLETED")
        assertThat(devices().map { it["device_token_hash"] }).containsExactly(InboxPushDeviceToken.hash("token-active"))
        assertThat(tokens.findByMemberId(me).map { it.token }).containsExactly("token-withdrawn")
        assertThat(recovery.processDue()).isZero()
    }

    @Test
    fun `재시도를 기다리는 동안 수신자가 탈퇴하면 다시 보내지 않고 기기별 행에 이유를 남긴다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        provider.sendResult = InboxPushSendResult.Retryable("HTTP_503")
        recovery.processDue()
        provider.sendResult = null
        jdbc.update("update members set status = 'WITHDRAWN', deleted_at = '2026-12-29 03:00:30' where member_id = ?", me.value)
        clock.now = now.plus(Duration.ofMinutes(1))

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deliveries().single()["status"]).isEqualTo("CANCELLED")
        assertThat(deviceStatus("token-a")).isEqualTo("CANCELLED")
        assertThat(device("token-a")["error_code"]).isEqualTo("RECIPIENT_WITHDRAWN")
    }

    @Test
    fun `준비 단계에서 예외가 나는 작업이 한 주기 분량만큼 쌓여도 시각만 미뤄져 뒤의 작업이 다음 주기에 처리된다`() {
        register(me, "token-a")
        register(other, "token-b")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        (1..InboxPushPolicy.RECOVERY_BATCH_SIZE).forEach { round ->
            tx.executeWithoutResult {
                pushInbox.recordWithPush(
                    me,
                    pushDraft("gathering:$round:invited", TestInboxNotificationType.GATHERING_INVITED, "GATHERING", round.toLong()),
                    InboxPushOptions.immediate(validUntil),
                )
            }
        }
        record(other, "coffee-chat:request:31:requested")
        // 모임 영역의 원본 조회가 계속 실패하는 상황.
        gatheringGuard.failure = IllegalStateException("원본 조회 실패를 흉내 냅니다")

        // 첫 주기는 앞에 쌓인 작업만으로 한 주기 분량을 다 쓴다.
        assertThat(recovery.processDue()).isEqualTo(InboxPushPolicy.RECOVERY_BATCH_SIZE)

        assertThat(provider.sendRequests).isEmpty()
        // 선점은 롤백돼 상태와 시도 횟수는 그대로이고, 다음 시도 시각만 미뤄진다.
        val postponed =
            count(
                "inbox_push_deliveries where status = 'PENDING' and attempt_count = 0 and claim_token is null " +
                    "and next_attempt_at = '2026-12-29 03:01:00'",
            )
        assertThat(postponed).isEqualTo(InboxPushPolicy.RECOVERY_BATCH_SIZE.toLong())
        assertThat(count("inbox_push_deliveries where next_attempt_at = '2026-12-29 03:00:00'")).isEqualTo(1)
        assertThat(devices()).isEmpty()

        clock.now = now.plus(Duration.ofMinutes(1))
        recovery.processDue()

        assertThat(provider.sentTokens).containsExactly("token-b")
        assertThat(deliveryStatusOf(other)).isEqualTo("COMPLETED")
    }

    @Test
    fun `다른 실행자가 선점했거나 아직 시각이 안 됐거나 이미 끝난 작업의 시각은 미루지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val id = deliveryId()
        val delay: (Int) -> Duration = { Duration.ofMinutes(10) }

        // 처리할 시각이 된 대기 작업만 미룬다.
        assertThat(tx.execute { deliveryRepository.postpone(id, now, delay) }).isTrue()
        assertThat(count("inbox_push_deliveries where status = 'PENDING' and next_attempt_at = '2026-12-29 03:10:00'")).isEqualTo(1)
        // 아직 시각이 안 된 작업은 그대로 둔다.
        assertThat(tx.execute { deliveryRepository.postpone(id, now, delay) }).isFalse()

        // 다른 실행자가 선점해 처리 중인(선점이 살아 있는) 작업은 건드리지 않는다.
        clock.now = now.plus(Duration.ofMinutes(10))
        val processing = AtomicReference<Pair<Boolean?, String>>()
        provider.duringSend = {
            val postponed = tx.execute { deliveryRepository.postpone(id, clock.now, delay) }
            processing.set(postponed to deliveries().single()["status"].toString())
        }
        assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(processing.get()).isEqualTo(false to "PROCESSING")

        // 이미 끝난 작업도 그대로 둔다.
        clock.now = clock.now.plus(Duration.ofHours(1))
        assertThat(tx.execute { deliveryRepository.postpone(id, clock.now, delay) }).isFalse()
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `기기별 행에 요청할 때의 토큰 등록을 남기고 접수 뒤 다시 등록된 토큰은 영수증이 무효여도 지우지 않는다`() {
        register(me, "kept")
        register(me, "gone")
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        val registrationsAtSend = tokens.findByMemberId(me).associate { it.token to it.id!!.value }
        assertThat(device("kept")["notification_token_id"]).isEqualTo(registrationsAtSend.getValue("kept"))
        assertThat(device("gone")["notification_token_id"]).isEqualTo(registrationsAtSend.getValue("gone"))

        // 접수 뒤 로그아웃했다가 같은 토큰으로 다시 로그인하면 등록 행이 새로 생긴다.
        tx.executeWithoutResult { tokens.deleteByMemberIdAndToken(me, "kept") }
        register(me, "kept")
        val registeredAgain = tokens.findByMemberIdAndToken(me, "kept")!!.id!!.value
        assertThat(registeredAgain).isNotEqualTo(registrationsAtSend.getValue("kept"))
        provider.receipts["ticket-kept"] = InboxPushReceipt.DeviceNotRegistered
        provider.receipts["ticket-gone"] = InboxPushReceipt.DeviceNotRegistered
        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)

        assertThat(receiptChecker.checkDue()).isEqualTo(2)

        assertThat(deviceStatus("kept")).isEqualTo("TOKEN_INVALID")
        assertThat(deviceStatus("gone")).isEqualTo("TOKEN_INVALID")
        // 보낼 때의 등록이 그대로인 토큰만 지워지고, 그 뒤에 새로 만든 등록은 남는다.
        assertThat(tokens.findByMemberId(me).map { it.id!!.value }).containsExactly(registeredAgain)
    }

    @Test
    fun `요청을 보낸 뒤 같은 토큰을 다시 등록했으면 무효 티켓이 와도 새 등록은 지우지 않고 재시도 때는 그때의 등록을 남긴다`() {
        register(me, "token-a")
        register(me, "token-b")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        provider.tickets["token-a"] = InboxPushTicket.DeviceNotRegistered
        provider.tickets["token-b"] = InboxPushTicket.Throttled("MessageRateExceeded")
        provider.duringSend = {
            provider.duringSend = null
            tx.executeWithoutResult {
                tokens.deleteByMemberIdAndToken(me, "token-a")
                tokens.deleteByMemberIdAndToken(me, "token-b")
            }
            register(me, "token-a")
            register(me, "token-b")
        }

        recovery.processDue()

        assertThat(deviceStatus("token-a")).isEqualTo("TOKEN_INVALID")
        assertThat(deviceStatus("token-b")).isEqualTo("RETRY_WAITING")
        assertThat(tokens.findByMemberId(me).map { it.token }).containsExactlyInAnyOrder("token-a", "token-b")
        val firstRegistration = device("token-b")["notification_token_id"]

        provider.tickets.clear()
        clock.now = now.plus(Duration.ofMinutes(1))
        recovery.processDue()

        assertThat(provider.sendRequests.last().map { it.token }).containsExactly("token-b")
        assertThat(deviceStatus("token-b")).isEqualTo("TICKETED")
        assertThat(device("token-b")["attempt_count"]).isEqualTo(2)
        assertThat(device("token-b")["notification_token_id"])
            .isEqualTo(tokens.findByMemberIdAndToken(me, "token-b")!!.id!!.value)
            .isNotEqualTo(firstRegistration)
        // 다시 보내지 않은 기기의 행은 그대로다.
        assertThat(device("token-a")["attempt_count"]).isEqualTo(1)
    }

    @Test
    fun `준비 트랜잭션이 작업을 읽은 뒤 토큰을 조회하기 전에 다른 연결이 기기 주인을 바꿔 커밋하면 그 기기에는 보내지 않는다`() {
        register(me, "token-a")
        register(me, "token-b")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        val otherConnection =
            TransactionTemplate(transactionManager).apply {
                propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
            }
        val isolationInPrepare = AtomicReference<String>()
        // 재검사는 준비 트랜잭션이 작업을 선점하고 읽은 뒤, 토큰을 조회하기 전에 불린다.
        gatheringGuard.beforeCheck = {
            gatheringGuard.beforeCheck = null
            isolationInPrepare.set(jdbc.queryForObject("select @@transaction_isolation", String::class.java))
            // 준비 트랜잭션을 잠시 멈추고 다른 연결에서 커밋한다. 같은 기기로 다른 회원이 로그인한 상황이다.
            otherConnection.executeWithoutResult {
                tokens.deleteByTokenExceptMember("token-a", other)
                tokens.save(NotificationToken.create(other, "token-a"))
            }
        }

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sentTokens).containsExactly("token-b")
        assertThat(devices().map { it["device_token_hash"] }).containsExactly(InboxPushDeviceToken.hash("token-b"))
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
        assertThat(isolationInPrepare.get()).isEqualTo("READ-COMMITTED")
        // 준비 트랜잭션이 끝나면 연결의 격리 수준은 원래대로 돌아간다.
        assertThat(tx.execute { jdbc.queryForObject("select @@transaction_isolation", String::class.java) })
            .isEqualTo("REPEATABLE-READ")
    }

    @Test
    fun `선점 기한은 선점이 그대로일 때만 다시 잡히고 다른 실행자가 이어받았거나 끝난 작업에서는 바뀌지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val id = deliveryId()
        val lease = InboxPushPolicy.CLAIM_LEASE
        assertThat(tx.execute { deliveryRepository.claim(id, "claim-1", now, now.plus(lease)) }).isNotNull()

        // 기한(03:02:00)이 지났지만 아무도 이어받지 않았으면 그 시점부터 다시 잡는다.
        val late = now.plus(lease).plusSeconds(30)
        assertThat(tx.execute { deliveryRepository.renewClaim(id, "claim-1", late, late.plus(lease)) }).isTrue()
        assertThat(
            count(
                "inbox_push_deliveries where status = 'PROCESSING' and claim_token = 'claim-1' " +
                    "and attempt_count = 1 and next_attempt_at = '2026-12-29 03:04:30'",
            ),
        ).isEqualTo(1)
        // 다시 잡은 기한 안에서는 다른 실행자가 선점하지 못한다.
        val beforeExpiry = late.plus(lease).minusSeconds(1)
        assertThat(tx.execute { deliveryRepository.claim(id, "claim-2", beforeExpiry, beforeExpiry.plus(lease)) }).isNull()

        // 기한이 지나 다른 실행자가 이어받은 뒤에는 이전 선점이 기한을 다시 잡지 못하고 아무것도 바뀌지 않는다.
        val expired = late.plus(lease)
        assertThat(tx.execute { deliveryRepository.claim(id, "claim-2", expired, expired.plus(lease)) }).isNotNull()
        assertThat(tx.execute { deliveryRepository.renewClaim(id, "claim-1", expired, expired.plus(Duration.ofHours(1))) })
            .isFalse()
        assertThat(
            count(
                "inbox_push_deliveries where status = 'PROCESSING' and claim_token = 'claim-2' " +
                    "and attempt_count = 2 and next_attempt_at = '2026-12-29 03:06:30'",
            ),
        ).isEqualTo(1)

        // 끝난 작업의 기한도 다시 잡지 않는다.
        tx.executeWithoutResult { deliveryRepository.finish(id, "claim-2", InboxPushDeliveryStatus.COMPLETED, expired) }
        assertThat(tx.execute { deliveryRepository.renewClaim(id, "claim-2", expired, expired.plus(lease)) }).isFalse()
        assertThat(count("inbox_push_deliveries where status = 'COMPLETED' and next_attempt_at = '2026-12-29 03:06:30'"))
            .isEqualTo(1)
    }

    @Test
    fun `첫 묶음을 보내는 동안 선점 기한이 지났어도 아무도 이어받지 않았으면 기한을 다시 잡아 둘째 묶음을 보내는 동안 넘어가지 않는다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        record(me, "coffee-chat:request:31:requested")
        val resumedAt = now.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
        val renewedLeases = AtomicReference<Long>()
        val processedDuringSecondRequest = AtomicReference<Int>()
        provider.duringSend = {
            if (provider.sendRequests.size == 1) {
                clock.now = resumedAt
            } else {
                provider.duringSend = null
                renewedLeases.set(
                    count("inbox_push_deliveries where status = 'PROCESSING' and next_attempt_at = '2026-12-29 03:04:01'"),
                )
                // 기한을 다시 잡았으므로 복구 주기가 이 작업을 이어받지 않는다.
                processedDuringSecondRequest.set(recovery.processDue())
            }
        }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(renewedLeases.get()).isEqualTo(1)
        assertThat(processedDuringSecondRequest.get()).isZero()
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE, 1)
        assertThat(provider.sentTokens).containsExactlyInAnyOrderElementsOf(all)
        assertThat(devices().map { it["status"] }).containsOnly("TICKETED")
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `뒤 묶음 준비가 되풀이해 실패해도 한 기기에 요청하는 횟수는 상한을 넘지 않고 상한에 이른 기기는 그만둔다`() {
        val all = registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        val id = deliveryId()
        all.forEach { provider.tickets[it] = InboxPushTicket.Throttled("MessageRateExceeded") }
        // 첫 묶음을 보낸 뒤 둘째 묶음을 준비할 때마다 재검사가 예외로 끝난다.
        provider.duringSend = { gatheringGuard.failure = IllegalStateException("원본 조회 실패를 흉내 냅니다") }
        (1..InboxPushPolicy.MAX_ATTEMPTS).forEach { attempt ->
            gatheringGuard.failure = null
            assertThat(processor.process(id)).isEqualTo(InboxPushProcessResult.PREPARE_FAILED)
            clock.now = clock.now.plus(InboxPushPolicy.retryDelayAfter(attempt))
        }
        assertThat(provider.sendRequests.map { it.size })
            .containsOnly(InboxPushPolicy.SEND_BATCH_SIZE)
            .hasSize(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(count("inbox_push_deliveries where status = 'PENDING' and attempt_count = ${InboxPushPolicy.MAX_ATTEMPTS}"))
            .isEqualTo(1)

        gatheringGuard.failure = null
        processor.process(id)

        // 상한까지 요청한 첫 묶음의 기기에는 더 보내지 않고, 아직 요청하지 않은 한 대에만 보낸다.
        assertThat(provider.sendRequests.last()).hasSize(1)
        assertThat(provider.sentTokens.groupingBy { it }.eachCount().values.max()).isEqualTo(InboxPushPolicy.MAX_ATTEMPTS)
        assertThat(count("inbox_push_delivery_devices where attempt_count > ${InboxPushPolicy.MAX_ATTEMPTS}")).isZero()
        assertThat(
            count(
                "inbox_push_delivery_devices where status = 'GAVE_UP' and error_code = 'RETRY_EXHAUSTED' " +
                    "and attempt_count = ${InboxPushPolicy.MAX_ATTEMPTS}",
            ),
        ).isEqualTo(InboxPushPolicy.SEND_BATCH_SIZE.toLong())
        assertThat(deliveries().single()["status"]).isEqualTo("COMPLETED")
    }

    @Test
    fun `영수증 확인은 다른 연결이 잠근 기기별 행을 기다리지 않고 건너뛰어 나머지만 확인한다`() {
        (1..4).forEach { register(me, "device-$it") }
        record(me, "coffee-chat:request:31:requested")
        executor.awaitIdle()
        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
        val lockedRowId = device("device-1")["inbox_push_delivery_device_id"]
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            // 다른 연결이 기기별 행 하나를 잠근 채 트랜잭션을 열어 둔다.
            val holder =
                pool.submit {
                    tx.executeWithoutResult {
                        jdbc.queryForList(
                            "select inbox_push_delivery_device_id from inbox_push_delivery_devices " +
                                "where inbox_push_delivery_device_id = ? for update",
                            lockedRowId,
                        )
                        locked.countDown()
                        release.await(20, TimeUnit.SECONDS)
                    }
                }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()

            val checked = receiptChecker.checkDue()

            // 잠금이 아직 풀리지 않은 상태에서 돌아왔다. 기다렸다면 잠금이 풀린 뒤에 네 건을 모두 잡았을 것이다.
            assertThat(release.count).isEqualTo(1)
            assertThat(checked).isEqualTo(3)
            assertThat(provider.receiptRequests.single())
                .containsExactlyInAnyOrder("ticket-device-2", "ticket-device-3", "ticket-device-4")
            release.countDown()
            holder.get(10, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }

        // 건너뛴 행은 확인 시각이 그대로라 잠금이 풀리면 바로 다음 확인의 대상이 된다.
        assertThat(receiptChecker.checkDue()).isEqualTo(1)
        assertThat(provider.receiptRequests.last()).containsExactly("ticket-device-1")
    }

    @Test
    fun `무효 토큰 삭제는 등록 행 ID 와 주인이 모두 맞는 행만 지우고 다시 등록된 토큰은 이전 ID 로 지워지지 않는다`() {
        register(me, "token-a")
        register(other, "token-b")
        val mine = tokens.findByMemberIdAndToken(me, "token-a")!!.id!!
        val others = tokens.findByMemberIdAndToken(other, "token-b")!!.id!!

        // 주인이 다르면 지우지 않는다.
        assertThat(tokens.deleteByIdAndMemberId(others, me)).isZero()
        assertThat(tokens.deleteByIdAndMemberId(mine, other)).isZero()
        // 지웠다가 같은 토큰을 다시 등록하면 행이 새로 생기므로 이전 ID 로는 지워지지 않는다.
        tx.executeWithoutResult { tokens.deleteByMemberIdAndToken(me, "token-a") }
        register(me, "token-a")
        assertThat(tokens.deleteByIdAndMemberId(mine, me)).isZero()
        assertThat(count("notification_tokens")).isEqualTo(2)

        val registeredAgain = tokens.findByMemberIdAndToken(me, "token-a")!!.id!!
        assertThat(tokens.deleteByIdAndMemberId(registeredAgain, me)).isEqualTo(1)

        assertThat(tokens.findByMemberId(me)).isEmpty()
        assertThat(tokens.findByMemberId(other).map { it.id }).containsExactly(others)
    }

    @Test
    fun `유효 시간이 끝나기 직전에 준비를 마치면 한 번 보낸다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        clock.now = validUntil.minusSeconds(1)

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(provider.sendRequests).hasSize(1)
        assertThat(deviceStatus("token-a")).isEqualTo("TICKETED")
        assertThat(deliveryStatusOf(me)).isEqualTo("COMPLETED")
    }

    @Test
    fun `준비하는 동안 원본을 확인하다 유효 시간이 끝나면 보내지 않고 만료로 끝낸다`() {
        // 정확히 끝나는 시각과 그 1초 뒤. 선점할 때는 둘 다 유효 시간 안이다.
        listOf(validUntil, validUntil.plusSeconds(1)).forEachIndexed { index, movedTo ->
            fixture()
            register(me, "token-$index")
            executor.mode = SwitchableTaskExecutor.Mode.DROP
            recordGathering()
            clock.now = validUntil.minusSeconds(1)
            gatheringGuard.beforeCheck = { clock.now = movedTo }

            assertThat(recovery.processDue()).describedAs("movedTo=$movedTo").isEqualTo(1)

            assertThat(provider.sendRequests).describedAs("movedTo=$movedTo").isEmpty()
            assertThat(deliveryStatusOf(me)).isEqualTo("EXPIRED")
            assertThat(deliveries().single()["claim_token"]).isNull()
            assertThat(devices()).isEmpty()
            // 요청 중으로 남은 기기가 없으므로 선점 기한 뒤의 복구가 접수 불명을 만들지 않는다.
            clock.now = movedTo.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
            assertThat(recovery.processDue()).isZero()
            assertThat(devices()).isEmpty()
            assertThat(provider.sendRequests).isEmpty()
        }
    }

    @Test
    fun `둘째 묶음을 준비하는 동안 유효 시간이 끝나면 첫 묶음의 접수는 남기고 둘째 묶음은 보내지 않는다`() {
        registerOverOneBatch()
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        clock.now = validUntil.minusSeconds(1)
        val checks = java.util.concurrent.atomic.AtomicInteger()
        gatheringGuard.beforeCheck = { if (checks.incrementAndGet() == 2) clock.now = validUntil }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(devices()).hasSize(InboxPushPolicy.SEND_BATCH_SIZE).allSatisfy { assertThat(it["status"]).isEqualTo("TICKETED") }
        assertThat(deliveryStatusOf(me)).isEqualTo("EXPIRED")
        assertThat(deliveries().single()["claim_token"]).isNull()
    }

    @Test
    fun `준비를 커밋한 뒤 보내기 직전에 유효 시간이 끝나면 요청 중으로 남긴 기기를 만료로 닫고 보내지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        clock.now = validUntil.minusSeconds(1)
        gatheringGuard.beforeCheck = { expireAfterCommit() }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.CLOSED)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(device("token-a")["status"]).isEqualTo("EXPIRED")
        assertThat(device("token-a")["error_code"]).isEqualTo("VALID_UNTIL_PASSED")
        assertThat(deliveryStatusOf(me)).isEqualTo("EXPIRED")
        assertThat(deliveries().single()["claim_token"]).isNull()
        // 요청 중으로 남지 않았으므로 선점 기한 뒤의 복구가 접수 불명으로 바꾸지 않는다.
        clock.now = validUntil.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
        assertThat(recovery.processDue()).isZero()
        assertThat(deviceStatus("token-a")).isEqualTo("EXPIRED")
        assertThat(provider.sendRequests).isEmpty()
    }

    @Test
    fun `둘째 묶음을 커밋한 뒤 보내기 직전에 유효 시간이 끝나면 그 묶음과 재시도 대기 기기만 만료로 닫고 접수됐거나 접수 불명인 기기는 남긴다`() {
        // 묶음은 토큰 해시 순서로 나뉜다. 앞의 두 기기는 첫 묶음에, 마지막 기기는 둘째 묶음에 들어간다.
        val inOrder = registerOverOneBatch().sortedBy { InboxPushDeviceToken.hash(it) }
        val (throttled, unknown) = inOrder
        provider.tickets[throttled] = InboxPushTicket.Throttled("MessageRateExceeded")
        provider.tickets[unknown] = InboxPushTicket.Unrecognized
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        clock.now = validUntil.minusSeconds(1)
        val checks = java.util.concurrent.atomic.AtomicInteger()
        gatheringGuard.beforeCheck = { if (checks.incrementAndGet() == 2) expireAfterCommit() }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.SENT)
        assertThat(provider.sendRequests.map { it.size }).containsExactly(InboxPushPolicy.SEND_BATCH_SIZE)
        assertThat(devices().groupingBy { it["status"].toString() }.eachCount())
            .isEqualTo(mapOf("TICKETED" to InboxPushPolicy.SEND_BATCH_SIZE - 2, "UNCERTAIN" to 1, "EXPIRED" to 2))
        listOf(throttled, inOrder.last()).forEach { token ->
            assertThat(deviceStatus(token)).describedAs(token).isEqualTo("EXPIRED")
            assertThat(device(token)["error_code"]).isEqualTo("VALID_UNTIL_PASSED")
        }
        assertThat(deviceStatus(unknown)).isEqualTo("UNCERTAIN")
        assertThat(device(unknown)["error_code"]).isEqualTo("TICKET_STATUS_UNKNOWN")
        assertThat(deliveryStatusOf(me)).isEqualTo("EXPIRED")
        // 선점 기한 뒤의 복구가 보내지 않은 기기를 접수 불명으로 바꾸지 않는다.
        clock.now = validUntil.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
        assertThat(recovery.processDue()).isZero()
        assertThat(devices().count { it["status"] == "UNCERTAIN" }).isEqualTo(1)
        assertThat(provider.sendRequests).hasSize(1)
    }

    @Test
    fun `보내기 직전에 유효 시간이 끝났어도 다른 실행자가 이어받은 작업은 건드리지 않는다`() {
        register(me, "token-a")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        clock.now = validUntil.minusSeconds(1)
        gatheringGuard.beforeCheck = {
            expireAfterCommit {
                // 커밋 뒤 콜백에서는 앞 트랜잭션의 연결이 아직 묶여 있어 새 트랜잭션으로 연다.
                TransactionTemplate(transactionManager)
                    .apply { propagationBehavior = org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW }
                    .executeWithoutResult { jdbc.update("update inbox_push_deliveries set claim_token = 'another-worker'") }
            }
        }

        val result = processor.process(deliveryId())

        assertThat(result).isEqualTo(InboxPushProcessResult.CLAIM_LOST)
        assertThat(provider.sendRequests).isEmpty()
        assertThat(deviceStatus("token-a")).isEqualTo("SENDING")
        assertThat(deliveries().single()["claim_token"]).isEqualTo("another-worker")
        assertThat(deliveries().single()["status"]).isNotEqualTo("EXPIRED")
    }

    @Test
    fun `티켓 ID 가 저장 한도인 100자면 접수로 남기고 영수증도 그 ID 로 조회한다`() {
        val atLimit = "B".repeat(100)
        register(me, "normal")
        register(me, "at-limit")
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        provider.tickets["at-limit"] = InboxPushTicket.Accepted(atLimit)

        assertThat(recovery.processDue()).isEqualTo(1)

        assertThat(deviceStatus("normal")).isEqualTo("TICKETED")
        assertThat(deviceStatus("at-limit")).isEqualTo("TICKETED")
        assertThat(device("at-limit")["ticket_id"]).isEqualTo(atLimit)
        // 코드가 쓰는 한도는 배포 SQL 이 만든 컬럼의 문자 길이와 같다.
        assertThat(
            jdbc.queryForObject(
                "select character_maximum_length from information_schema.columns where table_schema = database() " +
                    "and table_name = 'inbox_push_delivery_devices' and column_name = 'ticket_id'",
                Long::class.java,
            ),
        ).isEqualTo(InboxPushPolicy.MAX_TICKET_ID_LENGTH.toLong())
        clock.now = now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
        assertThat(receiptChecker.checkDue()).isEqualTo(2)
        assertThat(provider.receiptRequests.flatten()).containsExactlyInAnyOrder("ticket-normal", atLimit)
    }

    @Test
    fun `저장할 수 없는 티켓 ID 가 섞여 있으면 그 기기만 접수 불명으로 두고 나머지 기기의 접수는 남긴다`() {
        val atLimit = "B".repeat(100)
        // 101자, 그리고 UTF-16 으로는 한도를 넘지만 글자 수로는 100자인 ID 와 101자인 ID.
        val overLimit = "C".repeat(101)
        val astralAtLimit = "\uD83D\uDE00".repeat(100)
        val astralOverLimit = "\uD83D\uDE00".repeat(101)
        listOf("normal", "at-limit", "over-limit", "astral-at-limit", "astral-over-limit", "gone", "throttled").forEach { register(me, it) }
        executor.mode = SwitchableTaskExecutor.Mode.DROP
        recordGathering()
        provider.tickets["at-limit"] = InboxPushTicket.Accepted(atLimit)
        provider.tickets["over-limit"] = InboxPushTicket.Accepted(overLimit)
        provider.tickets["astral-at-limit"] = InboxPushTicket.Accepted(astralAtLimit)
        provider.tickets["astral-over-limit"] = InboxPushTicket.Accepted(astralOverLimit)
        provider.tickets["gone"] = InboxPushTicket.DeviceNotRegistered
        provider.tickets["throttled"] = InboxPushTicket.Throttled("MessageRateExceeded")

        assertThat(recovery.processDue()).isEqualTo(1)

        // 결과를 저장한 직후
        assertThat(deviceStatus("normal")).isEqualTo("TICKETED")
        assertThat(deviceStatus("at-limit")).isEqualTo("TICKETED")
        assertThat(device("at-limit")["ticket_id"]).isEqualTo(atLimit)
        assertThat(deviceStatus("astral-at-limit")).isEqualTo("TICKETED")
        assertThat(device("astral-at-limit")["ticket_id"]).isEqualTo(astralAtLimit)
        listOf("over-limit", "astral-over-limit").forEach { token ->
            assertThat(deviceStatus(token)).describedAs(token).isEqualTo("UNCERTAIN")
            assertThat(device(token)["error_code"]).isEqualTo("TICKET_ID_TOO_LONG")
            assertThat(device(token)["ticket_id"]).isNull()
        }
        // 무효 기기의 토큰 정리와 일시 실패의 재시도 대기는 그대로다.
        assertThat(deviceStatus("gone")).isEqualTo("TOKEN_INVALID")
        assertThat(tokens.findByMemberId(me).map { it.token }).doesNotContain("gone")
        assertThat(deviceStatus("throttled")).isEqualTo("RETRY_WAITING")
        assertThat(provider.sendRequests).hasSize(1)

        // 선점 기한이 지난 뒤의 복구. 일시 실패 기기에만 다시 보내고 나머지 상태는 바뀌지 않는다.
        provider.tickets.remove("throttled")
        clock.now = now.plus(InboxPushPolicy.CLAIM_LEASE).plusSeconds(1)
        assertThat(recovery.processDue()).isEqualTo(1)
        assertThat(provider.sendRequests).hasSize(2)
        assertThat(provider.sendRequests[1].map { it.token }).containsExactly("throttled")
        assertThat(deviceStatus("normal")).isEqualTo("TICKETED")
        assertThat(deviceStatus("at-limit")).isEqualTo("TICKETED")
        assertThat(deviceStatus("astral-at-limit")).isEqualTo("TICKETED")
        assertThat(deviceStatus("over-limit")).isEqualTo("UNCERTAIN")
        assertThat(deviceStatus("astral-over-limit")).isEqualTo("UNCERTAIN")
        assertThat(deliveryStatusOf(me)).isEqualTo("COMPLETED")

        // 영수증은 저장된 티켓만 조회한다. 한도를 넘은 ID 는 잘라서 조회하지 않는다.
        clock.now = clock.now.plus(InboxPushPolicy.RECEIPT_FIRST_CHECK_DELAY)
        receiptChecker.checkDue()
        assertThat(provider.receiptRequests.flatten())
            .containsExactlyInAnyOrder("ticket-normal", atLimit, astralAtLimit, "ticket-throttled")
    }

    /**
     * 지금 열려 있는 준비 트랜잭션이 커밋된 직후에 유효 시간이 끝난 시각으로 옮긴다. 발송 직전 재검사 안에서 불러
     * 준비는 유효 시간 안에 끝났지만 보내기 전에 시간이 지난 상황을 만든다.
     */
    private fun expireAfterCommit(alsoAfterCommit: () -> Unit = {}) {
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
            object : org.springframework.transaction.support.TransactionSynchronization {
                override fun afterCommit() {
                    clock.now = validUntil
                    alsoAfterCommit()
                }
            },
        )
    }

    /** 프로세스 중단을 흉내 낸다. 발송 경로가 잡아서 처리하지 못하도록 RuntimeException 이 아닌 Error 로 둔다. */
    private class ProcessKilled : Error("process killed")

    private fun pushDraft(
        dedupKey: String,
        type: TestInboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
        targetType: String = "COFFEE_CHAT_REQUEST",
        targetId: Long = 31,
    ) = draft(type = type, targetType = targetType, targetId = targetId, occurredAt = now, dedupKey = dedupKey, pushRequested = true)

    private fun record(
        recipient: MemberId,
        dedupKey: String,
    ) {
        tx.executeWithoutResult {
            pushInbox.recordWithPush(recipient, pushDraft(dedupKey), InboxPushOptions.immediate(validUntil))
        }
    }

    /** 발송 직전 재검사([gatheringGuard])가 있는 모임 영역의 알림을 [me] 에게 기록한다. */
    private fun recordGathering() {
        tx.executeWithoutResult {
            pushInbox.recordWithPush(
                me,
                pushDraft("gathering:7:invited", TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING", targetId = 7),
                InboxPushOptions.immediate(validUntil),
            )
        }
    }

    private fun register(
        member: MemberId,
        token: String,
    ) {
        tokens.save(NotificationToken.create(member, token))
    }

    /** 한 요청에 담을 수 있는 수보다 하나 많은 기기를 [me] 에게 등록한다. */
    private fun registerOverOneBatch(): List<String> = (1..InboxPushPolicy.SEND_BATCH_SIZE + 1).map { "device-%03d".format(it) }.onEach { register(me, it) }

    private fun deliveryStatusOf(member: MemberId): String =
        jdbc.queryForObject(
            "select d.status from inbox_push_deliveries d " +
                "join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id where n.recipient_member_id = ?",
            String::class.java,
            member.value,
        )!!

    /** 두 테이블의 컬럼·인덱스·외래키를 비교할 수 있는 문자열로 모은다. */
    private fun structure(): List<String> {
        val tables = "('inbox_push_deliveries', 'inbox_push_delivery_devices')"
        val columns =
            jdbc.queryForList(
                "select concat('column:', TABLE_NAME, '.', COLUMN_NAME, ' ', COLUMN_TYPE, ' ', IS_NULLABLE, ' ', EXTRA) from information_schema.COLUMNS " +
                    "where TABLE_SCHEMA = database() and TABLE_NAME in $tables order by TABLE_NAME, ORDINAL_POSITION",
                String::class.java,
            )
        val indexes =
            jdbc.queryForList(
                "select concat('index:', TABLE_NAME, '.', INDEX_NAME, '(', group_concat(COLUMN_NAME order by SEQ_IN_INDEX), ') unique=', " +
                    "if(NON_UNIQUE = 0, 'true', 'false')) from information_schema.STATISTICS " +
                    "where TABLE_SCHEMA = database() and TABLE_NAME in $tables group by TABLE_NAME, INDEX_NAME, NON_UNIQUE order by TABLE_NAME, INDEX_NAME",
                String::class.java,
            )
        val foreignKeys =
            jdbc.queryForList(
                "select concat('fk:', TABLE_NAME, '.', CONSTRAINT_NAME, '->', REFERENCED_TABLE_NAME, ' ', DELETE_RULE) " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS where CONSTRAINT_SCHEMA = database() and TABLE_NAME in $tables order by TABLE_NAME",
                String::class.java,
            )
        return columns + indexes + foreignKeys
    }

    private fun deliveries(): List<Map<String, Any?>> = jdbc.queryForList("select * from inbox_push_deliveries order by inbox_push_delivery_id")

    private fun devices(): List<Map<String, Any?>> = jdbc.queryForList("select * from inbox_push_delivery_devices order by inbox_push_delivery_device_id")

    private fun device(token: String): Map<String, Any?> = jdbc.queryForMap("select * from inbox_push_delivery_devices where device_token_hash = ?", InboxPushDeviceToken.hash(token))

    private fun deviceStatus(token: String): String = device(token)["status"].toString()

    private fun deliveryId(): InboxPushDeliveryId = InboxPushDeliveryId(jdbc.queryForObject("select inbox_push_delivery_id from inbox_push_deliveries", Long::class.java)!!)

    private fun deliveryIdOf(member: MemberId): Long =
        jdbc.queryForObject(
            "select d.inbox_push_delivery_id from inbox_push_deliveries d " +
                "join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id where n.recipient_member_id = ?",
            Long::class.java,
            member.value,
        )!!

    private fun deliveriesOf(member: MemberId): Long =
        jdbc.queryForObject(
            "select count(*) from inbox_push_deliveries d " +
                "join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id where n.recipient_member_id = ?",
            Long::class.java,
            member.value,
        )!!

    private fun devicesOf(member: MemberId): Long =
        jdbc.queryForObject(
            "select count(*) from inbox_push_delivery_devices v " +
                "join inbox_push_deliveries d on d.inbox_push_delivery_id = v.inbox_push_delivery_id " +
                "join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id where n.recipient_member_id = ?",
            Long::class.java,
            member.value,
        )!!

    private fun count(tableAndCondition: String): Long = jdbc.queryForObject("select count(*) from $tableAndCondition", Long::class.java)!!

    companion object {
        private const val ACTOR = 99L

        @JvmStatic @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic @BeforeAll
        fun deploymentSchema(
            @Autowired jdbc: JdbcTemplate,
        ) = InboxPushMySqlSchema.recreate(jdbc)

        @JvmStatic @AfterAll
        fun dropDeploymentSchema(
            @Autowired jdbc: JdbcTemplate,
        ) = InboxPushMySqlSchema.drop(jdbc)

        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
