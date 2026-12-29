package core.it.notification

import core.application.notification.application.exception.InboxNotificationNotFoundException
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.application.service.InboxNotificationReadService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.inbox.presentation.response.InboxNotificationResponse
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.domain.notification.inbox.vo.InboxNotificationId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import core.persistence.notification.repository.InboxNotificationRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 실제 MySQL 에서 알림함의 트랜잭션 참여, 중복 키 무시, 조건부 읽음 처리, 보관 경계, 커서 정렬을 검증한다.
 * 원본 상태 변경은 회원 이름 변경으로 대신한다.
 * 회원 영구 삭제와의 순서 보장은 InboxNotificationMemberDeletionMySqlIntegrationTest 에서 검증한다.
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
    InboxNotificationQueryService::class,
    InboxNotificationReadService::class,
)
class InboxNotificationMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var inbox: InboxNotificationCommandUseCase

    @Autowired lateinit var port: InboxNotificationPersistencePort

    @Autowired lateinit var queries: InboxNotificationQueryService

    @Autowired lateinit var reads: InboxNotificationReadService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    // 출석용 최소 컨텍스트가 요구하는 빈. 알림함 시나리오에서는 호출하지 않는다.
    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    @MockitoBean lateinit var memberQueries: core.domain.member.port.inbound.MemberQueryUseCase

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @MockitoBean lateinit var roles: core.domain.authorization.port.inbound.RoleQueryUseCase

    @MockitoBean lateinit var notifications: core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase

    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val me = MemberId(1)
    private val other = MemberId(2)
    private lateinit var tx: TransactionTemplate

    @BeforeEach
    fun fixture() {
        tx = TransactionTemplate(transactionManager)
        clock.now = now
        jdbc.execute("delete from inbox_notifications")
        // 기록은 회원 행이 남아 있는 수신자에게만 되므로 시나리오에 나오는 수신자를 모두 만들어 둔다.
        jdbc.execute("delete from members where member_id in (1, 2, 3, 4)")
        (1L..4L).forEach { id ->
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
    fun `원본 변경이 롤백되면 같은 트랜잭션에서 기록한 알림도 남지 않는다`() {
        assertThatThrownBy {
            tx.executeWithoutResult {
                changeSource("변경 후")
                inbox.recordAll(listOf(me, other), draft(occurredAt = now, dedupKey = "coffee-chat:request:31:received"))
                assertThat(count()).isEqualTo(2)
                throw IllegalStateException("원본 처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(count()).isZero()
        assertThat(sourceName()).isEqualTo("변경 전")
    }

    @Test
    fun `트랜잭션 밖에서 기록하면 실패하고 아무것도 저장하지 않는다`() {
        assertThatThrownBy { inbox.record(me, draft(occurredAt = now, dedupKey = "k")) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy { inbox.recordAll(listOf(me, other), draft(occurredAt = now, dedupKey = "k")) }
            .isInstanceOf(IllegalTransactionStateException::class.java)

        assertThat(count()).isZero()
    }

    @Test
    fun `저장 포트를 트랜잭션 없이 직접 호출해도 실패하고 아무것도 저장하지 않는다`() {
        assertThatThrownBy { port.insertIfAbsent(listOf(me, other), draft(occurredAt = now, dedupKey = "k"), now) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThat(count()).isZero()

        tx.execute { port.insertIfAbsent(listOf(me, other), draft(occurredAt = now, dedupKey = "k"), now) }
        assertThat(count()).isEqualTo(2)
    }

    @Test
    fun `같은 사건을 다시 기록해도 한 행만 남고 호출한 트랜잭션은 그대로 커밋된다`() {
        tx.execute { inbox.record(me, draft(occurredAt = now, dedupKey = "coffee-chat:request:31:received", title = "처음")) }
        val firstId = jdbc.queryForObject("select inbox_notification_id from inbox_notifications", Long::class.java)

        tx.execute { status ->
            changeSource("변경 후")
            inbox.record(me, draft(occurredAt = now.plusSeconds(60), dedupKey = "coffee-chat:request:31:received", title = "재처리"))
            inbox.record(me, draft(occurredAt = now, dedupKey = "coffee-chat:request:31:reminder", title = "다른 사건"))
            assertThat(status.isRollbackOnly).isFalse()
        }

        assertThat(sourceName()).isEqualTo("변경 후")
        assertThat(jdbc.queryForList("select title from inbox_notifications order by inbox_notification_id", String::class.java))
            .containsExactly("처음", "다른 사건")
        assertThat(
            jdbc.queryForObject("select inbox_notification_id from inbox_notifications where title = '처음'", Long::class.java),
        ).isEqualTo(firstId)
        assertThat(
            jdbc.queryForObject("select cast(occurred_at as char) from inbox_notifications where title = '처음'", String::class.java),
        ).isEqualTo("2026-12-29 03:00:00.000000")
    }

    @Test
    fun `영역이 다르면 같은 중복 방지 키로 기록해도 두 알림이 모두 남는다`() {
        val key = "request:42:received"
        tx.execute {
            inbox.record(me, draft(occurredAt = now, dedupKey = key, title = "커피챗"))
            inbox.record(
                me,
                draft(type = TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING", occurredAt = now, dedupKey = key, title = "모임"),
            )
        }
        // 같은 영역에 다시 기록하면 영역별로 처음 알림만 남는다.
        tx.execute {
            inbox.record(me, draft(occurredAt = now, dedupKey = key, title = "커피챗 재처리"))
            inbox.record(
                me,
                draft(type = TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING", occurredAt = now, dedupKey = key, title = "모임 재처리"),
            )
        }

        assertThat(jdbc.queryForList("select concat(area, ':', title) from inbox_notifications order by area", String::class.java))
            .containsExactly("COFFEE_CHAT:커피챗", "GATHERING:모임")
        assertThat(list(me).notifications.map { it.title }).containsExactly("커피챗")
        assertThat(list(me, area = InboxNotificationArea.GATHERING).notifications.map { it.title }).containsExactly("모임")
    }

    @Test
    fun `회원 행이 없는 수신자는 건너뛰고 호출한 트랜잭션은 그대로 커밋된다`() {
        tx.execute { status ->
            changeSource("변경 후")
            inbox.recordAll(listOf(MemberId(900), me, MemberId(901), other), draft(occurredAt = now, dedupKey = "gathering:7:cancelled"))
            inbox.record(MemberId(900), draft(occurredAt = now, dedupKey = "gathering:7:remind-d1"))
            assertThat(status.isRollbackOnly).isFalse()
        }

        assertThat(sourceName()).isEqualTo("변경 후")
        assertThat(
            jdbc.queryForList("select recipient_member_id from inbox_notifications order by recipient_member_id", Long::class.java),
        ).containsExactly(1L, 2L)
    }

    @Test
    fun `여러 수신자는 수신자마다 한 행을 만들고 일부가 중복이면 나머지만 추가한다`() {
        tx.execute { inbox.recordAll(listOf(MemberId(3), me, MemberId(3)), draft(occurredAt = now, dedupKey = "gathering:cancelled:7")) }
        tx.execute { inbox.recordAll(listOf(me, other, MemberId(3), MemberId(4)), draft(occurredAt = now, dedupKey = "gathering:cancelled:7")) }
        tx.execute { inbox.recordAll(emptyList(), draft(occurredAt = now, dedupKey = "gathering:cancelled:8")) }

        assertThat(
            jdbc.queryForList("select recipient_member_id from inbox_notifications order by recipient_member_id", Long::class.java),
        ).containsExactly(1L, 2L, 3L, 4L)
    }

    @Test
    fun `같은 사건을 동시에 기록해도 수신자별 한 행만 남고 모든 트랜잭션이 커밋된다`() {
        val recipients = listOf(me, other, MemberId(3))

        val results =
            runConcurrently(12) { index ->
                tx.execute {
                    // 호출마다 수신자 순서를 다르게 줘도 저장 순서가 고정돼 교착 없이 끝나야 한다.
                    val ordered = if (index % 2 == 0) recipients else recipients.reversed()
                    inbox.recordAll(ordered, draft(occurredAt = now, dedupKey = "gathering:cancelled:7", title = "취소 $index"))
                }
            }

        assertThat(results.count { it.exceptionOrNull() is TimeoutException }).isZero()
        results.forEach { it.getOrThrow() }
        assertThat(count()).isEqualTo(3)
        assertThat(jdbc.queryForObject("select count(distinct recipient_member_id) from inbox_notifications", Long::class.java))
            .isEqualTo(3L)
    }

    @Test
    fun `푸시 요청 여부와 관계없이 저장하고 저장한 값은 조회에서 그대로 돌아온다`() {
        val occurredAt = Instant.parse("2026-12-29T02:59:59.123456789Z")
        tx.execute {
            inbox.record(me, draft(occurredAt = occurredAt, dedupKey = "in-app-only", pushRequested = false, payload = mapOf("round" to "2", "senderName" to "홍\"길동\"")))
            inbox.record(me, draft(occurredAt = occurredAt.minusSeconds(1), dedupKey = "with-push", pushRequested = true, category = InboxNotificationCategory.REMINDER, body = ""))
        }

        val listed = list(me).notifications

        assertThat(listed).hasSize(2)
        assertThat(listed[0].occurredAt).isEqualTo(Instant.parse("2026-12-29T02:59:59.123456Z"))
        assertThat(listed[0].payload).containsExactlyInAnyOrderEntriesOf(mapOf("round" to "2", "senderName" to "홍\"길동\""))
        assertThat(listed[0].category).isEqualTo(InboxNotificationCategory.RECEIVED)
        assertThat(listed[0].type).isEqualTo("COFFEE_CHAT_REQUEST_RECEIVED")
        assertThat(listed[0].targetType).isEqualTo("COFFEE_CHAT_REQUEST")
        assertThat(listed[0].isRead).isFalse()
        assertThat(listed[0].availableActions).isEmpty()
        assertThat(listed[0].targetStatus).isNull()
        assertThat(listed[1].payload).isEmpty()
        assertThat(listed[1].body).isEmpty()
        assertThat(
            jdbc.queryForList("select push_requested from inbox_notifications order by inbox_notification_id", Boolean::class.javaObjectType),
        ).containsExactly(false, true)
        assertThat(jdbc.queryForObject("select count(*) from inbox_notifications where payload is null", Long::class.java)).isEqualTo(1L)
    }

    @Test
    fun `탭과 필터와 수신자로 가려 조회하고 미읽음도 같은 범위로 알려준다`() {
        tx.execute {
            inbox.record(me, draft(occurredAt = now, dedupKey = "received", category = InboxNotificationCategory.RECEIVED))
            inbox.record(me, draft(occurredAt = now, dedupKey = "sent", type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_SENT, category = InboxNotificationCategory.SENT))
            inbox.record(me, draft(occurredAt = now, dedupKey = "reminder", type = TestInboxNotificationType.COFFEE_CHAT_REMINDER, category = InboxNotificationCategory.REMINDER))
            inbox.record(other, draft(occurredAt = now, dedupKey = "gathering", type = TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING"))
        }

        assertThat(list(me).notifications).hasSize(3)
        assertThat(list(me, filter = InboxNotificationFilter.RECEIVED).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REQUEST_RECEIVED")
        assertThat(list(me, filter = InboxNotificationFilter.SENT).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REQUEST_SENT")
        assertThat(list(me, filter = InboxNotificationFilter.REMINDER).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REMINDER")
        assertThat(list(me, area = InboxNotificationArea.GATHERING).notifications).isEmpty()
        assertThat(list(other).notifications).isEmpty()
        assertThat(list(other, area = InboxNotificationArea.GATHERING).notifications).hasSize(1)
        assertThat(queries.getUnreadStatus(me).areas.associate { it.area to it.hasUnread })
            .containsExactlyInAnyOrderEntriesOf(mapOf(InboxNotificationArea.COFFEE_CHAT to true, InboxNotificationArea.GATHERING to false))
        assertThat(queries.getUnreadStatus(other).areas.associate { it.area to it.hasUnread })
            .containsExactlyInAnyOrderEntriesOf(mapOf(InboxNotificationArea.COFFEE_CHAT to false, InboxNotificationArea.GATHERING to true))
        assertThat(queries.getUnreadStatus(MemberId(3)).hasUnread).isFalse()
    }

    @Test
    fun `커서로 끝까지 넘기면 같은 발생 시각이 페이지 경계에 걸려도 중복과 누락 없이 최신순으로 읽는다`() {
        tx.execute {
            (1..7).forEach { index ->
                inbox.record(me, draft(occurredAt = now.minusSeconds((index / 3).toLong()), dedupKey = "k$index", targetId = index.toLong()))
            }
            inbox.record(other, draft(occurredAt = now, dedupKey = "other"))
        }
        val idsByTarget =
            jdbc.query("select target_id, inbox_notification_id from inbox_notifications where recipient_member_id = 1") { rs, _ ->
                rs.getLong(1) to rs.getLong(2)
            }.toMap()

        val pages = mutableListOf<List<InboxNotificationResponse>>()
        var cursor: String? = null
        do {
            val page = list(me, cursor = cursor, size = 2)
            pages += page.notifications
            assertThat(page.hasNext).isEqualTo(page.nextCursor != null)
            cursor = page.nextCursor
        } while (cursor != null)

        assertThat(pages.map { it.size }).containsExactly(2, 2, 2, 1)
        // 발생 시각: 1·2번은 now, 3·4·5번은 1초 전, 6·7번은 2초 전. 같은 시각 안에서는 나중에 만든(ID 가 큰) 알림이 먼저다.
        assertThat(pages.flatten().map { it.targetId }).containsExactly(2L, 1L, 5L, 4L, 3L, 7L, 6L)
        assertThat(pages.flatten().map { it.notificationId }).containsExactlyElementsOf(listOf(2L, 1L, 5L, 4L, 3L, 7L, 6L).map(idsByTarget::getValue))
    }

    @Test
    fun `첫 페이지를 읽은 뒤 새 알림이 생겨도 다음 페이지가 밀리거나 겹치지 않는다`() {
        tx.execute {
            (1..4).forEach { index ->
                inbox.record(me, draft(occurredAt = now.minusSeconds(index.toLong()), dedupKey = "k$index", targetId = index.toLong()))
            }
        }
        val first = list(me, size = 2)

        tx.execute { inbox.record(me, draft(occurredAt = now.plusSeconds(1), dedupKey = "new", targetId = 99)) }
        val second = list(me, cursor = first.nextCursor, size = 2)

        assertThat(first.notifications.map { it.targetId }).containsExactly(1L, 2L)
        assertThat(second.notifications.map { it.targetId }).containsExactly(3L, 4L)
        assertThat(second.hasNext).isFalse()
    }

    @Test
    fun `발생한 지 30일이 지난 알림은 목록과 미읽음과 읽음 처리에서 같은 순간에 함께 빠진다`() {
        val occurredAt = Instant.parse("2026-11-29T03:00:00.000001Z")
        tx.execute { inbox.record(me, draft(occurredAt = occurredAt, dedupKey = "boundary")) }
        val id = InboxNotificationId(jdbc.queryForObject("select inbox_notification_id from inbox_notifications", Long::class.java)!!)

        clock.now = occurredAt.plus(InboxNotification.RETENTION)
        assertThat(list(me).notifications).hasSize(1)
        assertThat(queries.getUnreadStatus(me).hasUnread).isTrue()

        // 경계에서 마이크로초보다 작게 지난 시각은 세 경로가 모두 경계 시각으로 본다.
        // 드라이버가 남은 나노초를 반올림해도 목록·미읽음·읽음 처리의 판단이 갈리지 않아야 한다.
        listOf(500L, 800L).forEach { nanos ->
            clock.now = occurredAt.plus(InboxNotification.RETENTION).plusNanos(nanos)
            assertThat(list(me).notifications).`as`("list +${nanos}ns").hasSize(1)
            assertThat(queries.getUnreadStatus(me).hasUnread).`as`("unread +${nanos}ns").isTrue()
            reads.markAsRead(me, id)
            assertThat(readAt(id)).`as`("read +${nanos}ns").isEqualTo("2026-12-29 03:00:00.000001")
            jdbc.update("update inbox_notifications set read_at = null where inbox_notification_id = ?", id.value)
        }

        clock.now = occurredAt.plus(InboxNotification.RETENTION).plus(Duration.ofNanos(1_000))
        assertThat(list(me).notifications).isEmpty()
        assertThat(queries.getUnreadStatus(me).hasUnread).isFalse()
        assertThatThrownBy { reads.markAsRead(me, id) }.isInstanceOf(InboxNotificationNotFoundException::class.java)
        assertThat(readAt(id)).isNull()

        clock.now = occurredAt.plus(InboxNotification.RETENTION)
        reads.markAsRead(me, id)
        assertThat(readAt(id)).isEqualTo("2026-12-29 03:00:00.000001")
        // 읽은 알림은 보관 기간 안에 있어도 미읽음에서 빠지고 목록에는 남는다.
        assertThat(queries.getUnreadStatus(me).hasUnread).isFalse()
        assertThat(list(me).notifications.single().isRead).isTrue()
    }

    @Test
    fun `읽음 처리는 본인 알림에만 적용되고 다시 요청해도 처음 읽은 시각을 유지한다`() {
        tx.execute {
            inbox.record(me, draft(occurredAt = now, dedupKey = "mine"))
            inbox.record(other, draft(occurredAt = now, dedupKey = "others"))
        }
        val mine = idOf(me)
        val others = idOf(other)

        assertThatThrownBy { reads.markAsRead(me, others) }.isInstanceOf(InboxNotificationNotFoundException::class.java)
        assertThatThrownBy { reads.markAsRead(me, InboxNotificationId(Long.MAX_VALUE)) }
            .isInstanceOf(InboxNotificationNotFoundException::class.java)
        assertThat(readAt(others)).isNull()

        clock.now = now.plusSeconds(10)
        reads.markAsRead(me, mine)
        clock.now = now.plusSeconds(600)
        reads.markAsRead(me, mine)

        assertThat(readAt(mine)).isEqualTo("2026-12-29 03:00:10.000000")
        assertThat(readAt(others)).isNull()
        assertThat(list(me).notifications.single().readAt).isEqualTo(now.plusSeconds(10))
        assertThat(queries.getUnreadStatus(me).hasUnread).isFalse()
        assertThat(queries.getUnreadStatus(other).hasUnread).isTrue()
    }

    @Test
    fun `소유자 트랜잭션이 알림 행을 잠그고 있어도 다른 회원의 읽음 요청은 기다리지 않고 404 를 받는다`() {
        tx.execute { inbox.record(me, draft(occurredAt = now, dedupKey = "mine")) }
        val mine = idOf(me)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            // 소유자가 읽음 처리한 뒤 커밋하지 않고 행 잠금을 쥐고 있다.
            val owner =
                executor.submit(
                    Callable {
                        tx.executeWithoutResult {
                            reads.markAsRead(me, mine)
                            locked.countDown()
                            check(release.await(20, TimeUnit.SECONDS)) { "소유자 트랜잭션을 풀어주지 않았습니다" }
                        }
                    },
                )
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()

            // 행 잠금을 기다리면 잠금 대기 제한(기본 50초)까지 끝나지 않는다. 없는 알림과 같이 바로 404 여야 한다.
            val others = executor.submit(Callable { runCatching { reads.markAsRead(other, mine) }.exceptionOrNull() })
            assertThat(others.get(5, TimeUnit.SECONDS)).isInstanceOf(InboxNotificationNotFoundException::class.java)
            assertThat(owner.isDone).isFalse()

            release.countDown()
            owner.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }

        assertThat(readAt(mine)).isEqualTo("2026-12-29 03:00:00.000000")
        assertThat(queries.getUnreadStatus(me).hasUnread).isFalse()
    }

    @Test
    fun `같은 알림을 동시에 읽음 처리해도 모두 성공하고 읽은 시각은 하나로 남는다`() {
        tx.execute { inbox.record(me, draft(occurredAt = now, dedupKey = "mine")) }
        val mine = idOf(me)

        val results = runConcurrently(8) { reads.markAsRead(me, mine) }

        assertThat(results.count { it.exceptionOrNull() is TimeoutException }).isZero()
        results.forEach { it.getOrThrow() }
        assertThat(readAt(mine)).isEqualTo("2026-12-29 03:00:00.000000")
    }

    private fun list(
        member: MemberId,
        area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT,
        filter: InboxNotificationFilter = InboxNotificationFilter.ALL,
        cursor: String? = null,
        size: Int = 20,
    ) = queries.getNotifications(member, area, filter, cursor, size)

    private fun changeSource(name: String) {
        jdbc.update("update members set name = ? where member_id = 1", name)
    }

    private fun sourceName(): String? = jdbc.queryForObject("select name from members where member_id = 1", String::class.java)

    private fun count(): Long = jdbc.queryForObject("select count(*) from inbox_notifications", Long::class.java)!!

    private fun idOf(recipient: MemberId): InboxNotificationId =
        InboxNotificationId(
            jdbc.queryForObject(
                "select inbox_notification_id from inbox_notifications where recipient_member_id = ?",
                Long::class.java,
                recipient.value,
            )!!,
        )

    private fun readAt(id: InboxNotificationId): String? =
        jdbc.queryForObject(
            "select cast(read_at as char) from inbox_notifications where inbox_notification_id = ?",
            String::class.java,
            id.value,
        )

    private fun <T> runConcurrently(
        threadCount: Int,
        action: (Int) -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(threadCount)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threadCount)
        try {
            val futures =
                (0 until threadCount).map { index ->
                    executor.submit(
                        Callable {
                            ready.countDown()
                            start.await()
                            action(index)
                        },
                    )
                }
            ready.await(10, TimeUnit.SECONDS)
            start.countDown()
            return futures.map { future ->
                runCatching { future.get(20, TimeUnit.SECONDS) }
                    .recoverCatching { throw (it as? java.util.concurrent.ExecutionException)?.cause ?: it }
            }
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    companion object {
        @JvmStatic @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
