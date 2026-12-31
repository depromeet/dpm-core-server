package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.application.exception.CoffeeChatSettingExceptionCode
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.MONDAY_EVENING
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.SATURDAY_MORNING
import core.it.coffeeChat.setting.CoffeeChatSettingMySqlFixture.Companion.line
import core.persistence.member.repository.MemberRepository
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
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.DayOfWeek
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 실제 MySQL(배포 DDL)에서 회원 행 잠금이 설정 변경·회원 영구 삭제·다른 기능의 조회를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 회원 행 잠금을 쥔 채 멈춰 있는 동안 두 번째 요청이 InnoDB 잠금 대기에 들어간 것을 확인하고,
 *   앞 트랜잭션을 끝낸 뒤 두 번째 요청의 응답과 최종 상태를 본다. 순차 실행으로는 통과할 수 없다.
 * - 반복 경합 테스트: 여러 스레드로 같은 회원의 설정을 동시에 바꿔 "가능한 시간 없이 열린 설정"이 남지 않는지 본다.
 *   업무 규칙으로 거절된 열기(409) 외의 실패(교착, 잠금 대기 초과, 무결성 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatSettingMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatSettingConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatSettingCommandService

    @Autowired lateinit var businessCards: BusinessCardCommandService

    @Autowired lateinit var queryService: CoffeeChatSettingQueryService

    @Autowired lateinit var members: MemberRepository

    @Autowired lateinit var memberProfiles: MemberProfilePersistencePort

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatSettingMySqlFixture
    private lateinit var pool: ExecutorService

    private val memberId = MemberId(1L)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatSettingMySqlFixture(jdbc)
        fixture.reset()
        (1..MEMBER_COUNT).forEach { fixture.activeMember(it.toLong()) }
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    @Test
    fun `열기가 먼저 회원 행을 잠그면 마지막 가능한 시간 삭제는 기다렸다가 열린 설정을 함께 닫는다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = false)

        val open = holdOpen { commandService.changeOpen(memberId, true) }
        val delete = pool.submit(Callable { runCatching { commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null) } })
        assertWaitingForLock(delete, "삭제")
        // 열기가 아직 커밋되지 않았으므로 밖에서는 닫힘·1줄 그대로 보인다.
        assertThat(queryService.isOpen(memberId)).isFalse()
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)

        val opened = open.commit()
        val deleted = delete.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()

        assertThat(opened.isOpen).isTrue()
        assertThat(opened.availableTimes).hasSize(1)
        // 삭제는 열기가 커밋한 열림 상태를 읽고 판단했으므로 자동으로 닫았다고 알린다.
        assertThat(deleted.autoClosed).isTrue()
        assertThat(deleted.isOpen).isFalse()
        assertFinallyClosedWithoutTimes()
    }

    @Test
    fun `마지막 가능한 시간 삭제가 먼저 회원 행을 잠그면 열기는 기다렸다가 409 로 거절된다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = false)

        val delete = holdOpen { commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null) }
        val open = pool.submit(Callable { runCatching { commandService.changeOpen(memberId, true) } })
        assertWaitingForLock(open, "열기")
        // 삭제가 아직 커밋되지 않았으므로 밖에서는 가능한 시간이 남아 있는 것으로 보인다.
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)

        val deleted = delete.commit()
        val opened = open.get(WAIT_SECONDS, TimeUnit.SECONDS)

        // 닫힌 채로 지웠으니 자동 닫힘이 아니다.
        assertThat(deleted.autoClosed).isFalse()
        assertThat(deleted.isOpen).isFalse()
        // 열기는 잠금 전의 "1줄 있음"이 아니라 삭제가 커밋한 "0줄"을 읽고 거절됐다.
        assertCode(opened.exceptionOrNull(), CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME, "열기")
        assertFinallyClosedWithoutTimes()
    }

    @Test
    fun `명함 비공개 전환이 먼저 회원 행을 잠그면 열기는 기다렸다가 COFFEE_CHAT_SETTING-409-03 으로 거절된다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = false)

        val hide = holdOpen { businessCards.changeMyVisibility(memberId, isPublic = false) }
        val open = pool.submit(Callable { runCatching { commandService.changeOpen(memberId, true) } })
        assertWaitingForLock(open, "열기")
        hide.commit()

        val opened = open.get(WAIT_SECONDS, TimeUnit.SECONDS)
        assertCode(opened.exceptionOrNull(), CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD, "열기")
        assertThat(queryService.isOpen(memberId)).isFalse()
        assertThat(fixture.openWithPrivateCard()).isZero()
    }

    @Test
    fun `열기가 먼저 회원 행을 잠그면 명함 비공개 전환은 기다렸다가 방금 열린 커피챗까지 닫는다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = false)

        val open = holdOpen { commandService.changeOpen(memberId, true) }
        val hide = pool.submit(Callable { runCatching { businessCards.changeMyVisibility(memberId, isPublic = false) } })
        assertWaitingForLock(hide, "비공개 전환")

        assertThat(open.commit().isOpen).isTrue()
        assertThat(hide.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().isPublic).isFalse()
        assertThat(queryService.isOpen(memberId)).isFalse()
        assertThat(fixture.openWithPrivateCard()).isZero()
        assertThat(fixture.availableTimeCount(1)).isEqualTo(1)
    }

    @Test
    fun `공개 여부 변경과 열기가 뒤섞여도 커밋된 어느 시점에도 비공개인데 열린 상태가 없다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        val observations =
            observeWhile(
                observe = { assertThat(fixture.openWithPrivateCard()).describedAs("비공개인데 열린 설정").isZero() },
            ) {
                repeat(MIXED_ROUNDS) { round ->
                    val results =
                        runConcurrently<Any>(MIXED_THREADS) { index ->
                            when (index % 4) {
                                0 -> businessCards.changeMyVisibility(memberId, isPublic = false)
                                1 -> commandService.changeOpen(memberId, true)
                                2 -> businessCards.changeMyVisibility(memberId, isPublic = true)
                                else -> commandService.replaceAvailableTimes(memberId, listOf(SATURDAY_MORNING), isOpen = true)
                            }
                        }

                    // 비공개라서 거절된 열기 외의 실패(교착, 잠금 대기 초과 등)는 없어야 한다.
                    results.mapNotNull { it.exceptionOrNull() }.forEach {
                        assertCode(it, CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD, "round $round")
                    }
                }
            }

        assertThat(observations).describedAs("관측 횟수").isPositive()
    }

    @Test
    fun `회원 영구 삭제가 먼저 회원 행을 잠그면 저장은 기다렸다가 MEMBER-404-04 로 끝나고 행을 남기지 않는다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        val purge = holdOpen { purge(1) }
        val save =
            pool.submit(
                Callable { runCatching { commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true) } },
            )
        val open = pool.submit(Callable { runCatching { commandService.changeOpen(memberId, false) } })
        assertWaitingForLock(save, "저장")
        assertWaitingForLock(open, "열어두기 변경", waiters = 2)

        purge.commit()

        // 외래키 위반(500)이 아니라 업무 오류로 끝난다.
        assertCode(save.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "저장")
        assertCode(open.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "열어두기 변경")
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isZero()
        assertThat(fixture.settingCount(1)).isZero()
        assertThat(fixture.orphanRows()).isZero()
        assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isZero()
    }

    @Test
    fun `저장이 먼저 회원 행을 잠그면 회원 영구 삭제는 기다렸다가 방금 저장된 행까지 함께 지운다`() {
        val save = holdOpen { commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true) }
        val purge = pool.submit(Callable { runCatching { readCommitted().executeWithoutResult { purge(1) } } })
        assertWaitingForLock(purge, "영구 삭제")

        val saved = save.commit()
        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()

        assertThat(saved.isOpen).isTrue()
        assertThat(saved.availableTimes).hasSize(2)
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isZero()
        assertThat(fixture.settingCount(1)).isZero()
        assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `회원 영구 삭제가 먼저 회원 행을 잠그면 명함 비공개 전환은 기다렸다가 MEMBER-404-04 로 끝난다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        val purge = holdOpen { purge(1) }
        val hide = pool.submit(Callable { runCatching { businessCards.changeMyVisibility(memberId, isPublic = false) } })
        assertWaitingForLock(hide, "비공개 전환")
        purge.commit()

        assertCode(hide.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "비공개 전환")
        assertNothingLeftAfterPurge()
    }

    @Test
    fun `명함 비공개 전환이 먼저 회원 행을 잠그면 회원 영구 삭제는 기다렸다가 명함과 닫힌 설정을 함께 지운다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        val hide = holdOpen { businessCards.changeMyVisibility(memberId, isPublic = false) }
        val purge = pool.submit(Callable { runCatching { readCommitted().executeWithoutResult { purge(1) } } })
        assertWaitingForLock(purge, "영구 삭제")

        assertThat(hide.commit().isPublic).isFalse()
        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertNothingLeftAfterPurge()
    }

    @Test
    fun `READ_COMMITTED 트랜잭션에서 회원 행을 잠근 뒤 읽은 isOpen 은 잠금을 기다리는 동안 커밋된 닫힘을 반영한다`() {
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        // 설정 변경(닫기)이 회원 행을 잠근 채 아직 커밋하지 않았다.
        val close = holdOpen { commandService.changeOpen(memberId, false) }
        // 신청 흐름을 흉내 낸다: READ_COMMITTED 트랜잭션에서 대상 회원 행을 잠근 뒤 같은 트랜잭션에서 열림 여부를 읽는다.
        val request =
            pool.submit(
                Callable {
                    readCommitted().execute {
                        checkNotNull(memberProfiles.lockProfile(memberId.value))
                        queryService.isOpen(memberId)
                    }
                },
            )
        assertWaitingForLock(request, "신청 흐름의 회원 행 잠금")

        close.commit()

        assertThat(request.get(WAIT_SECONDS, TimeUnit.SECONDS)).describedAs("잠금 뒤에 읽은 열림 여부").isFalse()
    }

    @Test
    fun `잠그기 전에 먼저 읽은 REPEATABLE_READ 트랜잭션은 그 사이 커밋된 닫힘을 보지 못한다`() {
        // 호출 계약(READ_COMMITTED 로 시작하고 잠근 뒤에 읽기)을 어겼을 때의 결과를 고정해, 계약이 왜 필요한지 남긴다.
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)
        val firstRead = CountDownLatch(1)
        val closed = CountDownLatch(1)

        val request =
            pool.submit(
                Callable {
                    repeatableRead().execute {
                        val before = queryService.isOpen(memberId)
                        firstRead.countDown()
                        check(closed.await(WAIT_SECONDS, TimeUnit.SECONDS))
                        checkNotNull(memberProfiles.lockProfile(memberId.value))
                        before to queryService.isOpen(memberId)
                    }
                },
            )
        check(firstRead.await(WAIT_SECONDS, TimeUnit.SECONDS))
        commandService.changeOpen(memberId, false)
        closed.countDown()

        // 닫힘은 이미 커밋됐지만, 첫 조회 때 고정된 스냅샷 때문에 잠근 뒤에도 열려 있는 것으로 읽는다.
        assertThat(request.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(true to true)
        assertThat(queryService.isOpen(memberId)).isFalse()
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
            assertThat(fixture.availableTimeCount(1)).isZero()
            assertThat(fixture.openWithoutAvailableTime()).describedAs("round $round 불변식").isZero()
            if (open.isSuccess) openedFirst++ else deletedFirst++
        }

        println("[coffee-chat-setting] 열기 대 마지막 삭제 ${RACE_ROUNDS}회: 열기 먼저 $openedFirst, 삭제 먼저 $deletedFirst")
        assertThat(openedFirst + deletedFirst).isEqualTo(RACE_ROUNDS)
    }

    @Test
    fun `여러 열기와 삭제 재등록이 뒤섞여도 커밋된 어느 시점에도 불변식이 깨지지 않는다`() {
        val observations =
            observeWhile(
                observe = {
                    assertThat(fixture.openWithoutAvailableTime())
                        .describedAs("실행 도중 가능한 시간 없이 열린 설정이 관측됨")
                        .isZero()
                },
            ) {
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
                    assertThat(fixture.settingCount(1)).isEqualTo(1)
                }
            }

        assertThat(observations).describedAs("관측 횟수").isPositive()
    }

    /** 이 반복 검사는 확률적이다. 결정적 근거는 [CoffeeChatSettingMySqlIntegrationTest] 의 Com_select 단일 문 증명이다. */
    @Test
    fun `조회 포트와 본인 설정 조회는 설정 변경과 겹쳐도 열려 있는데 가능한 시간이 없는 조합을 돌려주지 않는다`() {
        // 저장된 상태는 항상 "열림이면 가능한 시간 한 줄 이상"이다. 조회가 열림 여부와 가능한 시간을 따로 읽으면
        // READ_COMMITTED 에서는 그 사이에 커밋된 "마지막 줄 삭제 + 닫힘"이 섞여 저장된 적 없는 조합이 나온다.
        commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)

        val observations =
            observeWhile(
                observers = SNAPSHOT_OBSERVERS,
                observe = {
                    readCommitted().executeWithoutResult {
                        val setting = queryService.getSetting(memberId)
                        assertThat(setting.isOpen && setting.availableTimes.isEmpty())
                            .describedAs("조회 포트가 열림인데 가능한 시간이 없는 설정을 돌려줌")
                            .isFalse()
                        val mine = queryService.getMySetting(memberId)
                        assertThat(mine.isOpen && mine.availableTimes.isEmpty())
                            .describedAs("본인 설정 조회가 열림인데 가능한 시간이 없는 설정을 돌려줌")
                            .isFalse()
                    }
                },
            ) {
                repeat(SNAPSHOT_ROUNDS) {
                    // 마지막 줄을 지워 함께 닫히게 한 뒤, 다시 등록하면서 연다.
                    commandService.replaceAvailableTimes(memberId, emptyList(), isOpen = null)
                    commandService.replaceAvailableTimes(memberId, listOf(MONDAY_EVENING), isOpen = true)
                }
            }

        // 관측이 변경과 실제로 겹쳤는지는 세지 않는다. 변경이 도는 동안 관측을 몇 번 했는지만 남긴다.
        println("[coffee-chat-setting] 설정 변경 ${SNAPSHOT_ROUNDS * 2}회가 도는 동안 관측 횟수 $observations")
        assertThat(observations).describedAs("관측 횟수").isGreaterThan(SNAPSHOT_ROUNDS)
    }

    @Test
    fun `같은 회원의 동시 최초 저장은 설정 행 하나와 한 요청의 줄만 남긴다`() {
        repeat(FIRST_SAVE_ROUNDS) { round ->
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
            assertThat(fixture.settingCount(1)).isEqualTo(1)
            val setting = queryService.getSetting(memberId)
            assertThat(setting.isOpen).isTrue()
            assertThat(setting.availableTimes).hasSize(2)
            assertThat(setting.availableTimes.map { it.memo }.distinct()).describedAs("round $round 줄이 섞이지 않음").hasSize(1)
        }
    }

    @Test
    fun `설정이 없는 회원의 열기와 첫 가능한 시간 등록이 동시에 와도 순서대로 처리된다`() {
        repeat(FIRST_SAVE_ROUNDS) { round ->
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
            assertThat(fixture.openWithoutAvailableTime()).isZero()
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
            assertThat(fixture.count("select count(*) from coffee_chat_settings")).isEqualTo(MEMBER_COUNT)
            assertThat(queryService.findOpenMemberIds((1..MEMBER_COUNT).map { MemberId(it.toLong()) })).hasSize(MEMBER_COUNT)
            assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isBetween(MEMBER_COUNT, MEMBER_COUNT * 2)

            // 다음 회차는 모두 지우는 요청과 다시 등록하는 요청을 섞는다.
            val cleared =
                runConcurrently(MEMBER_COUNT) { index ->
                    commandService.replaceAvailableTimes(MemberId((index + 1).toLong()), emptyList(), isOpen = null)
                }
            cleared.forEach { assertThat(it.exceptionOrNull()).isNull() }
            assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isZero()
            assertThat(fixture.openWithoutAvailableTime()).isZero()
        }
    }

    @Test
    fun `회원 영구 삭제와 같은 회원의 설정 변경이 동시에 와도 교착이나 외래키 오류 없이 끝나고 고아 행이 남지 않는다`() {
        var appliedBeforeDelete = 0
        var rejectedAfterDelete = 0

        repeat(PURGE_ROUNDS) { round ->
            val id = 100L + round
            val target = MemberId(id)
            fixture.activeMember(id)
            commandService.replaceAvailableTimes(target, listOf(MONDAY_EVENING), isOpen = true)

            val results =
                runConcurrently<Any>(4) { index ->
                    when (index) {
                        0 -> readCommitted().executeWithoutResult { purge(id) }
                        1 -> commandService.replaceAvailableTimes(target, listOf(MONDAY_EVENING, SATURDAY_MORNING), isOpen = true)
                        2 -> commandService.changeOpen(target, false)
                        else -> commandService.replaceAvailableTimes(target, emptyList(), isOpen = null)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("round $round 영구 삭제").isNull()
            // 설정 변경은 삭제보다 먼저 잠갔으면 성공하고, 삭제 뒤에 잠갔으면 MEMBER-404-04 다. 그 밖의 실패는 없어야 한다.
            results.drop(1).forEachIndexed { index, result ->
                val failure = result.exceptionOrNull()
                if (failure == null) {
                    appliedBeforeDelete++
                } else {
                    assertCode(failure, MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND, "round $round 요청 ${index + 1}")
                    rejectedAfterDelete++
                }
            }
            assertThat(fixture.count("select count(*) from members where member_id = ?", id)).describedAs("round $round 회원").isZero()
            assertThat(fixture.settingCount(id)).describedAs("round $round 설정").isZero()
            assertThat(fixture.orphanRows()).describedAs("round $round 고아 행").isZero()
        }

        println(
            "[coffee-chat-setting] 영구 삭제 대 설정 변경 ${PURGE_ROUNDS}회(회당 변경 3건): " +
                "삭제 전 반영 $appliedBeforeDelete, 삭제 후 거절 $rejectedAfterDelete",
        )
        assertThat(appliedBeforeDelete + rejectedAfterDelete).isEqualTo(PURGE_ROUNDS * 3)
        // 다른 회원의 행은 건드리지 않는다.
        assertThat(fixture.count("select count(*) from members where member_id between 1 and $MEMBER_COUNT")).isEqualTo(MEMBER_COUNT)
    }

    /** 영구 삭제 서비스가 실행하는 저장소 호출 그대로: 회원 행을 잠근 뒤 회원과 딸린 행을 지운다. */
    private fun purge(memberId: Long) {
        check(members.lockApprovalTargets(listOf(memberId)).isNotEmpty())
        members.hardDeleteById(MemberId(memberId))
    }

    private fun assertNothingLeftAfterPurge() {
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isZero()
        assertThat(fixture.count("select count(*) from business_cards where member_id = 1")).isZero()
        assertThat(fixture.settingCount(1)).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    private fun assertFinallyClosedWithoutTimes() {
        assertThat(queryService.isOpen(memberId)).describedAs("최종 열림").isFalse()
        assertThat(fixture.availableTimeCount(1)).describedAs("최종 가능한 시간 줄 수").isZero()
        assertThat(fixture.openWithoutAvailableTime()).describedAs("불변식").isZero()
    }

    private fun assertCannotOpen(
        failure: Throwable,
        description: String,
    ) = assertCode(failure, CoffeeChatSettingExceptionCode.CANNOT_OPEN_WITHOUT_AVAILABLE_TIME, description)

    private fun assertCode(
        failure: Throwable?,
        expected: ExceptionCode,
        description: String,
    ) {
        assertThat(failure).describedAs(description).isInstanceOf(BusinessException::class.java)
        assertThat((failure as BusinessException).getCode()).describedAs(description).isEqualTo(expected)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun repeatableRead(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ }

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
        waiters: Int = 1,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (memberRowLockWaiters() < waiters && !request.isDone && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        assertThat(request.isDone).describedAs("$description 요청은 앞 트랜잭션이 끝날 때까지 끝나면 안 된다").isFalse()
        assertThat(memberRowLockWaiters()).describedAs("$description 요청이 회원 행 잠금 대기 중").isGreaterThanOrEqualTo(waiters)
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

    /**
     * [work] 가 도는 동안 [observe] 를 별도 스레드에서 되풀이하고, 관측한 횟수를 돌려준다.
     * 관측 스레드가 예외(단언 실패, SQL 오류)로 죽거나 제때 멈추지 않으면 그 실패가 그대로 테스트 실패가 된다.
     */
    private fun observeWhile(
        observers: Int = 1,
        observe: () -> Unit,
        work: () -> Unit,
    ): Int {
        val observing = AtomicBoolean(true)
        val started = CountDownLatch(observers)
        val futures =
            (0 until observers).map {
                pool.submit(
                    Callable {
                        started.countDown()
                        var count = 0
                        while (observing.get()) {
                            observe()
                            count++
                        }
                        count
                    },
                )
            }
        check(started.await(WAIT_SECONDS, TimeUnit.SECONDS)) { "관측 스레드가 시작되지 않았습니다" }
        val workFailure = runCatching(work).exceptionOrNull()
        observing.set(false)
        val observed =
            runCatching {
                futures.sumOf {
                    try {
                        // 멈추지 않으면 TimeoutException 이 그대로 나간다.
                        it.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    }
                }
            }
        if (workFailure != null) {
            observed.exceptionOrNull()?.let(workFailure::addSuppressed)
            throw workFailure
        }
        return observed.getOrThrow()
    }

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
        private const val MEMBER_COUNT = 8
        private const val RACE_ROUNDS = 60
        private const val MIXED_ROUNDS = 25
        private const val MIXED_THREADS = 12
        private const val FIRST_SAVE_ROUNDS = 15
        private const val FIRST_SAVE_THREADS = 8
        private const val PURGE_ROUNDS = 20
        private const val SNAPSHOT_ROUNDS = 200
        private const val SNAPSHOT_OBSERVERS = 4
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) = CoffeeChatSettingMySqlFixture.cleanUp(jdbc)

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
