package core.it.notification

import core.application.support.FakeInboxPushProvider
import core.application.support.FakeInboxPushSendGuard
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.it.support.DeploymentSqlSchema
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableAsync
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * 알림함 푸시 MySQL 통합 테스트의 조립. 운영처럼 @Async 를 켜되, 커밋 직후의 즉시 시도를 실행할지 버릴지
 * 테스트가 정할 수 있는 실행기를 쓴다. 공급자는 가짜라서 실제 Expo 로는 아무것도 나가지 않는다.
 */
@TestConfiguration
@EnableAsync
class InboxPushMySqlTestConfig {
    @Bean
    fun inboxPushProvider(): FakeInboxPushProvider = FakeInboxPushProvider()

    @Bean
    fun taskExecutor(): SwitchableTaskExecutor = SwitchableTaskExecutor()

    /** 모임 영역에만 발송 직전 재검사를 둔다. 커피챗 영역은 구현이 없는 경우를 대표한다. */
    @Bean
    fun gatheringPushGuard(): FakeInboxPushSendGuard = FakeInboxPushSendGuard(InboxNotificationArea.GATHERING)
}

/** @Async 작업을 실제 스레드에서 실행하거나, 서버 중단·실행기 포화를 흉내 내어 버리거나 거부한다. */
class SwitchableTaskExecutor : TaskExecutor, DisposableBean {
    enum class Mode {
        /** 다른 스레드에서 실행한다. */
        RUN,

        /** 받기만 하고 실행하지 않는다. 커밋 직후 서버가 중단된 상황이다. */
        DROP,

        /** 받지 않는다. 실행기 대기열이 가득 찬 상황이다. */
        REJECT,
    }

    @Volatile var mode: Mode = Mode.RUN
    val dropped = AtomicInteger()
    private val delegate = Executors.newFixedThreadPool(4)
    private val running = ConcurrentLinkedQueue<Future<*>>()

    override fun execute(task: Runnable) {
        when (mode) {
            Mode.RUN -> running += delegate.submit(task)
            Mode.DROP -> dropped.incrementAndGet()
            Mode.REJECT -> throw TaskRejectedException("테스트용 실행기가 작업을 받지 않습니다")
        }
    }

    /** 지금까지 받은 작업이 모두 끝날 때까지 기다린다. */
    fun awaitIdle() {
        while (true) {
            val next = running.poll() ?: return
            next.get(30, TimeUnit.SECONDS)
        }
    }

    override fun destroy() {
        delegate.shutdownNow()
    }
}

/**
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키가 없다. 회원 삭제 때의 연쇄 삭제는 배포 SQL 의 외래키에 기대므로
 * 두 테이블을 배포 DDL 로 다시 만들어 검증하고, 끝나면 지워서 다른 테스트의 스키마 재생성을 막지 않게 한다.
 */
object InboxPushMySqlSchema {
    const val SQL_FILE = "2612291400_create_inbox_push_deliveries.sql"
    val TABLES_IN_DROP_ORDER = listOf("inbox_push_delivery_devices", "inbox_push_deliveries")

    fun recreate(jdbc: JdbcTemplate) = DeploymentSqlSchema.recreate(jdbc, SQL_FILE, TABLES_IN_DROP_ORDER)

    fun drop(jdbc: JdbcTemplate) = TABLES_IN_DROP_ORDER.forEach { jdbc.execute("drop table if exists $it") }

    /** 배포할 때처럼 파일의 모든 문장(START TRANSACTION, COMMIT, VERIFY 조회 포함)을 한 연결에서 순서대로 실행한다. */
    fun applyWholeFile(jdbc: JdbcTemplate) {
        val statements =
            Files.readAllLines(locate())
                .filterNot { it.trimStart().startsWith("--") }
                .joinToString("\n")
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        check(statements.count { it.startsWith("CREATE TABLE", ignoreCase = true) } == TABLES_IN_DROP_ORDER.size)
        jdbc.execute(
            ConnectionCallback { connection ->
                connection.createStatement().use { statement -> statements.forEach(statement::execute) }
            },
        )
    }

    private fun locate(): Path {
        val dbDirectory =
            generateSequence(Paths.get("").toAbsolutePath()) { it.parent }
                .map { it.resolve("db") }
                .firstOrNull { it.isDirectory() && it.resolve("README.md").toFile().isFile }
                ?: error("저장소의 db 디렉터리를 찾지 못했습니다")
        val matches =
            Files.walk(dbDirectory).use { paths ->
                paths.filter { Files.isRegularFile(it) && it.name == SQL_FILE }.toList()
            }
        return matches.single()
    }
}
