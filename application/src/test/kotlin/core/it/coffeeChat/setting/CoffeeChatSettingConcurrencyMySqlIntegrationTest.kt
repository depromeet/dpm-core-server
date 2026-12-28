package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.common.exception.BusinessException
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.DayOfWeek
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 실제 MySQL 에서 "가능한 시간 없이 열린 설정" 이 남지 않는지 검증한다.
 * 회원 행 잠금과 그 뒤의 최신 조회는 Fake 로 재현할 수 없어 여러 스레드로 같은 회원의 설정을 동시에 바꿔 본다.
 * 업무 규칙으로 거절된 열기(409) 외의 실패(교착, 잠금 대기 초과, 무결성 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatSettingMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatSettingConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatSettingCommandService

    @Autowired lateinit var queryService: CoffeeChatSettingQueryService

    @Autowired lateinit var jdbc: JdbcTemplate

    private val memberId = MemberId(1L)

    @BeforeEach
    fun fixture() {
        jdbc.execute("delete from coffee_chat_available_times")
        jdbc.execute("delete from coffee_chat_settings")
        jdbc.execute("delete from members where member_id between 1 and $MEMBER_COUNT")
        (1..MEMBER_COUNT).forEach { id ->
            jdbc.update(
                "insert into members (member_id, name, signup_email, email, part, status, created_at, updated_at) " +
                    "values (?, ?, ?, ?, 'SERVER', 'ACTIVE', '2020-01-01', '2020-01-01')",
                id,
                "회원$id",
                "member$id@example.com",
                "member$id@example.com",
            )
        }
    }

    @Test
    fun `설정이 없는 회원은 닫힘으로 조회되고 저장한 줄은 요일 묶음과 순서 그대로 복원된다`() {
        assertThat(queryService.getMySetting(memberId).isOpen).isFalse()
        assertThat(queryService.getMySetting(memberId).availableTimes).isEmpty()
        assertThat(count("select count(*) from coffee_chat_settings")).isZero()

        val saved =
            commandService.replaceAvailableTimes(
                memberId,
                listOf(
                    line(listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.THURSDAY), "19:00", "21:30", "저녁만 가능해요"),
                    line(DayOfWeek.values().toList(), "00:00", "00:30"),
                    line(listOf(DayOfWeek.SATURDAY), "10:00", "23:30"),
                ),
                isOpen = true,
            )

        val read = queryService.getMySetting(memberId)
        assertThat(read.isOpen).isTrue()
        assertThat(read.availableTimes).isEqualTo(saved.availableTimes)
        assertThat(read.availableTimes.map { it.daysOfWeek })
            .containsExactly(
                listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY, DayOfWeek.SUNDAY),
                DayOfWeek.values().toList(),
                listOf(DayOfWeek.SATURDAY),
            )
        assertThat(read.availableTimes.map { Triple(it.startTime, it.endTime, it.memo) })
            .containsExactly(
                Triple("19:00", "21:30", "저녁만 가능해요"),
                Triple("00:00", "00:30", null),
                Triple("10:00", "23:30", null),
            )
        assertThat(queryService.findOpenMemberIds(listOf(memberId, MemberId(2L)))).containsExactly(memberId)

        // 다시 저장하면 이전 줄은 남지 않는다.
        commandService.replaceAvailableTimes(memberId, listOf(line(listOf(DayOfWeek.FRIDAY), "09:00", "10:00")), isOpen = null)
        assertThat(count("select count(*) from coffee_chat_available_times where member_id = 1")).isEqualTo(1)
        assertThat(count("select count(*) from coffee_chat_settings where member_id = 1")).isEqualTo(1)
    }

    @Test
    fun `열기와 마지막 가능한 시간 삭제가 동시에 와도 가능한 시간 없이 열린 상태가 남지 않는다`() {
        var openedFirst = 0
        var deletedFirst = 0

        repeat(RACE_ROUNDS) { round ->
            commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = false)

            val results =
                runConcurrently<CoffeeChatAvailableTimesReplaceResponse?>(2) { index ->
                    if (index == 0) {
                        commandService.changeOpen(memberId, true)
                        null
                    } else {
                        commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
                    }
                }

            val open = results[0]
            val delete = results[1]
            assertThat(delete.exceptionOrNull()).describedAs("round $round 삭제").isNull()
            open.exceptionOrNull()?.let { assertCannotOpen(it, "round $round 열기") }
            // 열기가 먼저 끝났다면 삭제가 함께 닫았어야 하고, 삭제가 먼저 끝났다면 열기는 거절됐어야 한다.
            assertThat(requireNotNull(delete.getOrThrow()).autoClosed)
                .describedAs("round $round 자동 닫힘")
                .isEqualTo(open.isSuccess)
            assertThat(queryService.isOpen(memberId)).describedAs("round $round 최종 열림").isFalse()
            assertThat(count("select count(*) from coffee_chat_available_times where member_id = 1")).isZero()
            assertThat(openWithoutAvailableTime()).describedAs("round $round 불변식").isZero()
            if (open.isSuccess) openedFirst++ else deletedFirst++
        }

        println("[coffee-chat-setting] 열기 대 마지막 삭제 ${RACE_ROUNDS}회: 열기 먼저 $openedFirst, 삭제 먼저 $deletedFirst")
        assertThat(openedFirst + deletedFirst).isEqualTo(RACE_ROUNDS)
    }

    @Test
    fun `여러 열기와 삭제 재등록이 뒤섞여도 커밋된 어느 시점에도 불변식이 깨지지 않는다`() {
        val violationSeen = AtomicBoolean(false)
        val sampling = AtomicBoolean(true)
        val sampler =
            Thread {
                while (sampling.get()) {
                    if (openWithoutAvailableTime() > 0) violationSeen.set(true)
                }
            }.apply { start() }

        try {
            repeat(MIXED_ROUNDS) { round ->
                val results =
                    runConcurrently(MIXED_THREADS) { index ->
                        when (index % 6) {
                            0 -> commandService.changeOpen(memberId, true)
                            1 -> commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
                            2 -> commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)
                            3 -> commandService.changeOpen(memberId, false)
                            4 -> commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = null)
                            else -> commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = false)
                        }
                    }

                results.forEachIndexed { index, result ->
                    result.exceptionOrNull()?.let { assertCannotOpen(it, "round $round 요청 $index") }
                }
                val setting = queryService.getSetting(memberId)
                assertThat(setting.isOpen && setting.availableTimes.isEmpty()).describedAs("round $round 최종 상태").isFalse()
                assertThat(setting.availableTimes.size).isIn(0, 1, 2)
                assertThat(count("select count(*) from coffee_chat_settings where member_id = 1")).isEqualTo(1)
            }
        } finally {
            sampling.set(false)
            sampler.join(10_000)
        }

        assertThat(violationSeen.get()).describedAs("실행 도중 가능한 시간 없이 열린 설정이 관측됨").isFalse()
    }

    @Test
    fun `같은 회원의 동시 최초 저장은 설정 행 하나와 한 요청의 줄만 남긴다`() {
        repeat(FIRST_SAVE_ROUNDS) { round ->
            jdbc.execute("delete from coffee_chat_available_times")
            jdbc.execute("delete from coffee_chat_settings")

            val results =
                runConcurrently(FIRST_SAVE_THREADS) { index ->
                    commandService.replaceAvailableTimes(
                        memberId,
                        listOf(
                            line(listOf(DayOfWeek.MONDAY), "10:00", "11:00", "요청$index"),
                            line(listOf(DayOfWeek.TUESDAY), "10:00", "11:00", "요청$index"),
                        ),
                        isOpen = true,
                    )
                }

            results.forEachIndexed { index, result ->
                assertThat(result.exceptionOrNull()).describedAs("round $round 요청 $index").isNull()
            }
            assertThat(count("select count(*) from coffee_chat_settings where member_id = 1")).isEqualTo(1)
            val setting = queryService.getSetting(memberId)
            assertThat(setting.isOpen).isTrue()
            assertThat(setting.availableTimes).hasSize(2)
            assertThat(setting.availableTimes.map { it.memo }.distinct()).describedAs("round $round 줄이 섞이지 않음").hasSize(1)
        }
    }

    @Test
    fun `설정이 없는 회원의 열기와 첫 가능한 시간 등록이 동시에 와도 순서대로 처리된다`() {
        repeat(FIRST_SAVE_ROUNDS) { round ->
            jdbc.execute("delete from coffee_chat_available_times")
            jdbc.execute("delete from coffee_chat_settings")

            val results =
                runConcurrently(2) { index ->
                    if (index == 0) {
                        commandService.changeOpen(memberId, true)
                    } else {
                        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = null)
                    }
                }

            assertThat(results[1].exceptionOrNull()).describedAs("round $round 등록").isNull()
            results[0].exceptionOrNull()?.let { assertCannotOpen(it, "round $round 열기") }
            // 등록이 먼저 끝났을 때만 열기가 성공한다.
            assertThat(queryService.isOpen(memberId)).isEqualTo(results[0].isSuccess)
            assertThat(queryService.getSetting(memberId).availableTimes).hasSize(1)
            assertThat(openWithoutAvailableTime()).isZero()
        }
    }

    @Test
    fun `서로 다른 회원의 동시 저장과 삭제는 서로를 막거나 교착시키지 않는다`() {
        repeat(FIRST_SAVE_ROUNDS) { round ->
            val results =
                runConcurrently(MEMBER_COUNT * 2) { index ->
                    val member = MemberId((index % MEMBER_COUNT + 1).toLong())
                    if (index < MEMBER_COUNT) {
                        commandService.replaceAvailableTimes(member, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
                    } else {
                        commandService.replaceAvailableTimes(member, listOf(SATURDAY_MORNING), isOpen = true)
                    }
                }

            results.forEachIndexed { index, result ->
                assertThat(result.exceptionOrNull()).describedAs("round $round 요청 $index").isNull()
            }
            assertThat(count("select count(*) from coffee_chat_settings")).isEqualTo(MEMBER_COUNT)
            assertThat(queryService.findOpenMemberIds((1..MEMBER_COUNT).map { MemberId(it.toLong()) })).hasSize(MEMBER_COUNT)
            assertThat(count("select count(*) from coffee_chat_available_times")).isBetween(MEMBER_COUNT, MEMBER_COUNT * 2)

            // 다음 회차는 모두 지우는 요청과 다시 등록하는 요청을 섞는다.
            val cleared =
                runConcurrently(MEMBER_COUNT) { index ->
                    commandService.replaceAvailableTimes(MemberId((index + 1).toLong()), emptyList(), isOpen = null)
                }
            cleared.forEach { assertThat(it.exceptionOrNull()).isNull() }
            assertThat(count("select count(*) from coffee_chat_available_times")).isZero()
            assertThat(openWithoutAvailableTime()).isZero()
        }
    }

    private fun assertCannotOpen(
        failure: Throwable,
        description: String,
    ) {
        assertThat(failure).describedAs(description).isInstanceOf(BusinessException::class.java)
        assertThat((failure as BusinessException).getCode())
            .describedAs(description)
            .isEqualTo(CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME)
    }

    private fun openWithoutAvailableTime(): Int =
        count(
            "select count(*) from coffee_chat_settings s where s.is_open = true " +
                "and not exists (select 1 from coffee_chat_available_times t where t.member_id = s.member_id)",
        )

    private fun count(sql: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java))

    private fun <T> runConcurrently(
        count: Int,
        task: (Int) -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(count)
        try {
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
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        private const val MEMBER_COUNT = 8
        private const val RACE_ROUNDS = 60
        private const val MIXED_ROUNDS = 25
        private const val MIXED_THREADS = 12
        private const val FIRST_SAVE_ROUNDS = 15
        private const val FIRST_SAVE_THREADS = 8

        private val MONDAY_EVENING = line(listOf(DayOfWeek.MONDAY), "19:00", "21:00")
        private val SATURDAY_MORNING = line(listOf(DayOfWeek.SATURDAY), "10:00", "12:00")

        private fun line(
            days: List<DayOfWeek>,
            start: String,
            end: String,
            memo: String? = null,
        ) = CoffeeChatAvailableTimeRequest(daysOfWeek = days, startTime = start, endTime = end, memo = memo)

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
