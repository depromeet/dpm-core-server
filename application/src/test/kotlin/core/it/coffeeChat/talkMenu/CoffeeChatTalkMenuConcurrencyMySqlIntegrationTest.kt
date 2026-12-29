package core.it.coffeeChat.talkMenu

import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.MutableClock
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.talkMenu.CoffeeChatTalkMenuMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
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
 * 실제 MySQL(배포 DDL)에서 두 당사자의 회원 행 잠금이 같은 약속의 선택·해제와 회원 영구 삭제를 순서대로 세우는지,
 * 메뉴 행 잠금이 세트 교체와 선택·해제를 순서대로 세우는지, 기수 잠금이 동시에 온 세트 교체를 순서대로 세우는지 검증한다.
 *
 * - 순서를 고정한 테스트: 한 트랜잭션이 잠금(회원 행, 메뉴 행, 기수)을 쥔 채 멈춰 있는 동안 두 번째 요청이 그 테이블의
 *   InnoDB 잠금 대기에 들어간 것을 확인하고, 앞 트랜잭션을 끝낸 뒤 두 번째 요청의 결과와 최종 상태를 본다.
 *   순차 실행으로는 통과할 수 없다. 두 번째 요청은 서비스가 선언한 격리 수준으로 실행되므로, 잠금을 기다린 뒤에
 *   앞 트랜잭션의 커밋을 실제로 읽는지도 함께 드러난다.
 * - 반복 경합 테스트: 여러 스레드가 동시에 요청해도 (약속, 참여자, 메뉴)의 기록이 한 건을 넘지 않고, 지워진 신청을 가리키는
 *   기록이 남지 않으며, 세트 교체와 엇갈린 선택·해제가 응답한 그대로만 기록을 바꾸는지 본다.
 *   업무 규칙으로 거절된 요청 외의 실패(교착, 잠금 대기 초과, 유니크·외래키 오류)는 하나도 허용하지 않는다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatTalkMenuMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatTalkMenuConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var selectionService: CoffeeChatTalkMenuSelectionService

    @Autowired lateinit var queryService: CoffeeChatTalkMenuQueryService

    @Autowired lateinit var commandService: CoffeeChatTalkMenuCommandService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var menuPort: CoffeeChatTalkMenuPersistencePort

    @Autowired lateinit var selectionPort: CoffeeChatTalkMenuSelectionPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatTalkMenuMySqlFixture
    private lateinit var pool: ExecutorService
    private lateinit var menus: List<Long>
    private var requestId = 0L

    private val requester = MemberId(1)
    private val receiver = MemberId(2)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatTalkMenuMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..4L).forEach { fixture.deeper(it) }
        fixture.organizer(ORGANIZER_A)
        fixture.organizer(ORGANIZER_B)
        menus = fixture.menuSet()
        requestId = fixture.appointment(1, 2)
        pool = Executors.newCachedThreadPool()
    }

    @AfterEach
    fun stopThreads() {
        pool.shutdownNow()
        pool.awaitTermination(30, TimeUnit.SECONDS)
    }

    // ---------- 같은 약속의 선택 대 해제 ----------

    @Test
    fun `선택이 커밋되기 전에 온 해제는 회원 행에서 기다렸다가 그 선택을 보고 지운다`() {
        val select = holdOpen { select(requester, menus[0]) }
        val deselect = pool.submit(Callable { runCatching { select(requester, menus[0], selected = false) } })
        assertWaitingForLock(deselect, "해제")
        // 선택이 아직 커밋되지 않아 밖에서는 기록이 없다.
        assertThat(fixture.selectionCount()).isZero()

        assertThat(select.commit().selectedCount).isEqualTo(1)

        val result = deselect.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(result.selectedCount).isZero()
        assertThat(fixture.selectionCount()).isZero()
    }

    @Test
    fun `해제가 커밋되기 전에 온 선택은 회원 행에서 기다렸다가 다시 기록을 남긴다`() {
        select(requester, menus[0])

        val deselect = holdOpen { select(requester, menus[0], selected = false) }
        val reselect = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(reselect, "선택")
        assertThat(fixture.selectionCount()).isEqualTo(1)

        assertThat(deselect.commit().selectedCount).isZero()

        assertThat(reselect.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
    }

    @Test
    fun `상대의 선택이 커밋되기 전에 온 내 선택도 같은 약속이면 기다렸다가 각자 한 건씩 남긴다`() {
        val theirs = holdOpen { select(receiver, menus[0]) }
        val mine = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(mine, "내 선택")

        theirs.commit()

        // 기다린 뒤에도 내 응답에는 내 선택만 있다.
        assertThat(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow().selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}", "$requestId 2 ${menus[0]}")
    }

    @Test
    fun `같은 메뉴를 동시에 여러 번 골라도 기록은 한 건이고 실패가 없다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()

            val results = runConcurrently(THREADS) { select(requester, menus[round % 9]) }

            assertThat(outcomes(results, "선택 $round")).containsOnly(DONE)
            assertThat(results.map { it.getOrThrow().selectedCount }).containsOnly(1)
            assertThat(fixture.selectionRows()).describedAs("라운드 $round").containsExactly("$requestId 1 ${menus[round % 9]}")
        }
    }

    @Test
    fun `같은 메뉴의 선택과 해제가 동시에 와도 기록은 한 건을 넘지 않고 각 응답은 자기 요청의 결과를 담는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()
            val menuId = menus[round % 9]

            // 짝수 번째 요청은 고르고 홀수 번째 요청은 푼다.
            val results = runConcurrently(THREADS) { index -> select(requester, menuId, selected = index % 2 == 0) }

            assertThat(outcomes(results, "선택·해제 $round")).containsOnly(DONE)
            results.forEachIndexed { index, result ->
                // 응답은 회원 행 잠금을 쥔 채 읽으므로 방금 자기가 만든 상태다.
                assertThat(result.getOrThrow().menus.single { it.menuId == menuId }.selected)
                    .describedAs("라운드 $round 요청 $index")
                    .isEqualTo(index % 2 == 0)
            }
            val stored = fixture.selectionCount()
            assertThat(stored).describedAs("라운드 $round").isLessThanOrEqualTo(1)
            assertThat(board(requester).selectedCount).isEqualTo(stored)
        }
    }

    @Test
    fun `두 참여자가 동시에 고르고 풀어도 서로의 기록을 건드리지 않는다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()

            val selected =
                runConcurrently(THREADS) { index ->
                    select(if (index < 4) requester else receiver, menus[index % 4])
                }
            assertThat(outcomes(selected, "선택 $round")).containsOnly(DONE)
            assertThat(fixture.selectionCount("member_id = 1")).isEqualTo(4)
            assertThat(fixture.selectionCount("member_id = 2")).isEqualTo(4)

            // 신청한 회원은 모두 풀고, 받은 회원은 같은 메뉴를 다시 고른다.
            val mixed =
                runConcurrently(THREADS) { index ->
                    if (index < 4) select(requester, menus[index % 4], selected = false) else select(receiver, menus[index % 4])
                }
            assertThat(outcomes(mixed, "해제·선택 $round")).containsOnly(DONE)
            assertThat(fixture.selectionCount("member_id = 1")).describedAs("라운드 $round").isZero()
            assertThat(fixture.selectionCount("member_id = 2")).describedAs("라운드 $round").isEqualTo(4)
        }
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `영구 삭제가 커밋되기 전에 온 상대의 선택은 기다렸다가 없는 신청으로 끝나고 기록을 남기지 않는다`() {
        select(requester, menus[0])
        select(receiver, menus[1])

        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val mine = pool.submit(Callable { runCatching { select(requester, menus[2]) } })
        assertWaitingForLock(mine, "남는 회원의 선택")
        // 삭제가 아직 커밋되지 않아 밖에서는 그대로 보인다. 선택이 기다리지 않고 판정했다면 통과했을 상태다.
        assertThat(fixture.selectionCount()).isEqualTo(2)

        purge.commit()

        assertCode(mine.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), NOT_FOUND, "남는 회원의 선택")
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `영구 삭제가 커밋되기 전에 온 삭제되는 회원의 선택은 기다렸다가 회원 없음으로 끝난다`() {
        val purge = holdOpen { purgeService.purge(2, PURGE_ACTOR) }
        val theirs = pool.submit(Callable { runCatching { select(receiver, menus[0]) } })
        assertWaitingForLock(theirs, "삭제되는 회원의 선택")

        purge.commit()

        assertCode(theirs.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MEMBER_GONE, "삭제되는 회원의 선택")
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `선택이 커밋되기 전에 온 영구 삭제는 기다렸다가 그 선택 기록까지 지운다`() {
        val select = holdOpen { select(requester, menus[0]) }
        val purge = pool.submit(Callable { runCatching { purgeService.purge(2, PURGE_ACTOR) } })
        assertWaitingForLock(purge, "영구 삭제")
        assertThat(fixture.requests.requestCount()).isEqualTo(1)

        assertThat(select.commit().selectedCount).isEqualTo(1)

        purge.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.count("select count(*) from members where member_id = 1")).isEqualTo(1)
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `선택과 영구 삭제가 계속 엇갈려도 지워진 신청을 가리키는 선택 기록이 남지 않는다`() {
        val survivorRequest = fixture.appointment(3, 4)
        select(MemberId(3), menus[0], id = survivorRequest)

        repeat(PURGE_ROUNDS) { round ->
            val stay = 100L + round * 2
            val purged = stay + 1
            fixture.deeper(stay)
            fixture.deeper(purged)
            val id = fixture.appointment(stay, purged)
            select(MemberId(stay), menus[8], id = id)

            val results =
                runConcurrently<Any>(5) { index ->
                    when (index) {
                        0 -> purgeService.purge(purged, PURGE_ACTOR)
                        1, 2 -> select(MemberId(stay), menus[index], id = id)
                        else -> select(MemberId(purged), menus[index], id = id, selected = index == 3)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("라운드 $round 영구 삭제").isNull()
            // 삭제보다 먼저 처리된 선택은 성공하고, 뒤에 처리된 선택은 없는 신청 또는 없는 회원으로 끝난다.
            assertThat(outcomes(results.drop(1), "라운드 $round")).isSubsetOf(DONE, NOT_FOUND, MEMBER_GONE)
            assertThat(fixture.selectionCount("coffee_chat_request_id = $id")).describedAs("라운드 $round").isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", purged)).isZero()
            assertThat(fixture.count("select count(*) from members where member_id = ?", stay)).isEqualTo(1)
            assertThat(fixture.orphanRows()).describedAs("라운드 $round 고아 행").isZero()
        }

        // 무관한 약속의 기록은 끝까지 남는다.
        assertThat(fixture.selectionRows()).containsExactly("$survivorRequest 3 ${menus[0]}")
    }

    // ---------- 세트 교체 대 선택·해제 ----------

    @Test
    fun `세트 교체가 커밋되기 전에 온 내려가는 메뉴의 선택은 메뉴 행에서 기다렸다가 404-01 로 끝나고 기록을 남기지 않는다`() {
        val replace = holdOpen { replace(ORGANIZER_A, OTHER_SET) }
        val select = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(select, "선택", MENUS)
        // 교체가 아직 커밋되지 않아 밖에서는 예전 세트 그대로다. 선택이 기다리지 않고 판정했다면 기록을 남겼을 상태다.
        assertThat(activeSet()).isEqualTo(positioned(BASE_SET))
        assertThat(fixture.selectionCount()).isZero()

        assertThat(replace.commit().menus.map { it.content }).containsExactlyElementsOf(OTHER_SET)

        assertCode(select.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MENU_NOT_FOUND, "선택")
        assertThat(fixture.selectionCount()).isZero()
        val board = board(requester)
        assertThat(board.menus.map { it.content }).containsExactlyElementsOf(OTHER_SET)
        assertThat(board.selectedCount).isZero()
    }

    @Test
    fun `세트 교체가 커밋되기 전에 온 남는 메뉴의 선택은 기다렸다가 성공하고 응답에는 바뀐 자리의 그 메뉴가 고른 상태로 있다`() {
        val replace = holdOpen { replace(ORGANIZER_A, BASE_SET.reversed()) }
        val select = pool.submit(Callable { runCatching { select(requester, menus[0]) } })
        assertWaitingForLock(select, "선택", MENUS)

        replace.commit()

        val board = select.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(board.menus.map { it.content }).containsExactlyElementsOf(BASE_SET.reversed())
        val chosen = board.menus.single { it.menuId == menus[0] }
        assertThat(chosen.displayOrder).isEqualTo(9)
        assertThat(chosen.selected).isTrue()
        assertThat(board.selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
    }

    @Test
    fun `세트 교체가 커밋되기 전에 온 내려가는 메뉴의 해제는 메뉴 행에서 기다렸다가 404-01 로 끝나고 기록을 지우지 않는다`() {
        select(requester, menus[0])

        val replace = holdOpen { replace(ORGANIZER_A, OTHER_SET) }
        val deselect = pool.submit(Callable { runCatching { select(requester, menus[0], selected = false) } })
        assertWaitingForLock(deselect, "해제", MENUS)

        replace.commit()

        assertCode(deselect.get(WAIT_SECONDS, TimeUnit.SECONDS).exceptionOrNull(), MENU_NOT_FOUND, "해제")
        // 내려간 메뉴의 기록은 그대로 남고 세지 않는다.
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
        assertThat(board(requester).selectedCount).isZero()
    }

    @Test
    fun `선택이 커밋되기 전에 온 세트 교체는 메뉴 행에서 기다렸다가 끝나고 그 기록은 남되 세지 않는다`() {
        val select = holdOpen { select(requester, menus[0]) }
        val replace = pool.submit(Callable { runCatching { replace(ORGANIZER_A, OTHER_SET) } })
        assertWaitingForLock(replace, "세트 교체", MENUS)
        // 교체가 메뉴 행을 바꾸지 못했으므로 밖에서는 예전 세트 그대로다.
        assertThat(activeSet()).isEqualTo(positioned(BASE_SET))

        val selected = select.commit()
        assertThat(selected.menus.single { it.menuId == menus[0] }.selected).isTrue()
        assertThat(selected.selectedCount).isEqualTo(1)

        val set = replace.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(set.menus.map { it.content }).containsExactlyElementsOf(OTHER_SET)
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
        val board = board(requester)
        assertThat(board.menus.map { it.menuId }).doesNotContain(menus[0])
        assertThat(board.selectedCount).isZero()
        assertThat(board.totalCount).isEqualTo(9)

        // 같은 문구를 다시 올리면 그 메뉴가 기록과 함께 돌아온다.
        replace(ORGANIZER_A, BASE_SET)
        assertThat(board(requester).menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[0])
    }

    @Test
    fun `해제가 커밋되기 전에 온 세트 교체는 메뉴 행에서 기다렸다가 끝나고 해제는 그대로 반영된다`() {
        select(requester, menus[0])

        val deselect = holdOpen { select(requester, menus[0], selected = false) }
        val replace = pool.submit(Callable { runCatching { replace(ORGANIZER_A, OTHER_SET) } })
        assertWaitingForLock(replace, "세트 교체", MENUS)

        val deselected = deselect.commit()
        assertThat(deselected.menus.single { it.menuId == menus[0] }.selected).isFalse()

        replace.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.selectionCount()).isZero()
        assertThat(activeSet()).isEqualTo(positioned(OTHER_SET))
    }

    @Test
    fun `두 선택이 같은 메뉴를 함께 잠근 뒤 세트 교체가 줄을 서도 선택 기록 저장은 기다리지 않고 교착이 없다`() {
        // 서비스의 잠금 순서(메뉴 행 공유 잠금 → 선택 기록 저장) 사이에 교체의 배타 잠금 요청이 끼어든 상태를 만든다.
        // 선택 기록을 넣을 때 외래키 검사가 같은 메뉴 행의 공유 잠금을 다시 구한다. 이미 가진 잠금이라 교체 뒤에 줄을 서지
        // 않아야 한다. 줄을 선다면 교체와 서로를 기다려 InnoDB 가 한쪽을 교착으로 끝낸다.
        val otherRequest = fixture.appointment(3, 4)
        val menuId = CoffeeChatTalkMenuId(menus[0])
        val mine =
            holdOpen({ menuPort.lockById(menuId) }) {
                selectionPort.select(CoffeeChatRequestId(requestId), requester, menuId, NOW)
            }
        // 두 번째 선택도 같은 행을 바로 잠근다(공유 잠금). 기다렸다면 holdOpen 이 돌아오지 않는다.
        val theirs =
            holdOpen({ menuPort.lockById(menuId) }) {
                selectionPort.select(CoffeeChatRequestId(otherRequest), MemberId(3), menuId, NOW)
            }
        val replace = pool.submit(Callable { runCatching { replace(ORGANIZER_A, OTHER_SET) } })
        assertWaitingForLock(replace, "세트 교체", MENUS)

        mine.commit()
        // 한 선택이 끝나도 다른 선택이 잠금을 쥐고 있어 교체는 계속 기다린다.
        assertWaitingForLock(replace, "세트 교체", MENUS)
        theirs.commit()

        replace.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}", "$otherRequest 3 ${menus[0]}")
        assertThat(activeSet()).isEqualTo(positioned(OTHER_SET))
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `세트 교체와 선택·해제가 계속 엇갈려도 교착 없이 끝나고 성공한 요청만 응답한 그대로 기록을 바꾼다`() {
        repeat(RACE_ROUNDS) { round ->
            clearSelections()
            // 짝수 라운드는 고르려는 메뉴가 내려가는 교체, 홀수 라운드는 다시 올라오는 교체다.
            val retiring = round % 2 == 0
            // 해제할 기록 한 건을 미리 둔다. 해제가 거절되면 남고, 성공하면 사라진다.
            fixture.selection(requestId, 2, menus[4])

            val results =
                runConcurrently<Any>(5) { index ->
                    when (index) {
                        0 -> replace(ORGANIZER_A, if (retiring) OTHER_SET else BASE_SET)
                        1, 2 -> select(requester, menus[index])
                        3 -> select(receiver, menus[index])
                        else -> select(receiver, menus[index], selected = false)
                    }
                }

            assertThat(results[0].exceptionOrNull()).describedAs("라운드 $round 교체").isNull()
            // 메뉴 행을 교체보다 먼저 잠갔는지에 따라 성공 또는 404-01 이다. 그 밖의 실패는 outcomes 가 걸러 낸다.
            val outcomes = outcomes(results.drop(1), "라운드 $round")
            assertThat(outcomes).describedAs("라운드 $round").isSubsetOf(DONE, MENU_NOT_FOUND)
            // 성공한 요청의 응답에는 그 메뉴가 요청한 상태로 들어 있다. 내려간 메뉴에 기록만 남기고 200 을 주지 않는다.
            (1..4).filter { outcomes[it - 1] == DONE }.forEach { index ->
                val board = results[index].getOrThrow() as CoffeeChatTalkMenuBoardResponse
                assertThat(board.menus.single { it.menuId == menus[index] }.selected)
                    .describedAs("라운드 $round 요청 $index")
                    .isEqualTo(index != 4)
            }
            // 기록은 성공한 선택만 남기고, 거절된 해제의 기록은 그대로다. 거절된 요청은 아무것도 바꾸지 않았다.
            val expected =
                listOfNotNull(
                    "$requestId 1 ${menus[1]}".takeIf { outcomes[0] == DONE },
                    "$requestId 1 ${menus[2]}".takeIf { outcomes[1] == DONE },
                    "$requestId 2 ${menus[3]}".takeIf { outcomes[2] == DONE },
                    "$requestId 2 ${menus[4]}".takeIf { outcomes[3] == MENU_NOT_FOUND },
                )
            assertThat(fixture.selectionRows()).describedAs("라운드 $round").containsExactlyElementsOf(expected)
            assertThat(activeSet())
                .describedAs("라운드 $round")
                .isEqualTo(positioned(if (retiring) OTHER_SET else BASE_SET))
            assertThat(fixture.orphanRows()).describedAs("라운드 $round 고아 행").isZero()
        }
        assertThat(fixture.menuCount()).isEqualTo(18)
    }

    // ---------- 세트 교체 대 세트 교체 ----------

    @Test
    fun `첫 교체가 커밋되기 전에 온 두 번째 교체는 기수 잠금에서 기다렸다가 첫 교체의 결과 위에 자기 세트를 올린다`() {
        val setA = (1..9).map { "가 메뉴$it" }
        val setB = (1..9).map { "나 메뉴$it" }

        val first = holdOpen { replace(ORGANIZER_A, setA) }
        val second = pool.submit(Callable { runCatching { replace(ORGANIZER_B, setB) } })
        assertWaitingForLock(second, "두 번째 교체", COHORTS)
        // 첫 교체가 아직 커밋되지 않아 밖에서는 예전 세트 그대로다.
        assertThat(activeSet()).isEqualTo(positioned(BASE_SET))
        assertThat(fixture.menuCount()).isEqualTo(9)

        assertThat(first.commit().menus.map { it.content }).containsExactlyElementsOf(setA)

        // 두 번째 교체는 기다린 뒤 첫 교체가 올린 세트를 읽고 내린다. 못 읽었다면 같은 자리에 두 메뉴가 올라가 유니크 키에 막힌다.
        val result = second.get(WAIT_SECONDS, TimeUnit.SECONDS).getOrThrow()
        assertThat(result.menus.map { it.content }).containsExactlyElementsOf(setB)
        assertThat(activeSet()).isEqualTo(positioned(setB))
        // 처음 넣은 9개와 두 세트 18개. 내려간 18개는 행이 남는다.
        assertThat(fixture.menuCount()).isEqualTo(27)
        assertThat(fixture.menuCount("display_order is null")).isEqualTo(18)

        // 같은 문구로 되돌리면 메뉴를 다시 쓰므로 행이 늘지 않는다.
        replace(ORGANIZER_A, setA)
        assertThat(activeSet()).isEqualTo(positioned(setA))
        assertThat(fixture.menuCount()).isEqualTo(27)
    }

    // ---------- 도우미 ----------

    private fun select(
        memberId: MemberId,
        menuId: Long,
        selected: Boolean = true,
        id: Long = requestId,
    ): CoffeeChatTalkMenuBoardResponse = selectionService.changeSelection(memberId, CoffeeChatRequestId(id), CoffeeChatTalkMenuId(menuId), selected)

    private fun board(memberId: MemberId): CoffeeChatTalkMenuBoardResponse = queryService.getBoard(memberId, CoffeeChatRequestId(requestId))

    private fun replace(
        organizerId: Long,
        contents: List<String>,
    ): CoffeeChatTalkMenuSetResponse = commandService.replaceMenus(MemberId(organizerId), contents)

    private fun clearSelections() {
        jdbc.execute("delete from coffee_chat_talk_menu_selections")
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

    /** 현재 기수의 세트에 올라와 있는 메뉴. "자리 문구" 형식이고 자리 순서다. 커밋된 상태만 보인다. */
    private fun activeSet(): List<String> =
        jdbc.queryForList(
            "select concat(display_order, ' ', content) from coffee_chat_talk_menus " +
                "where cohort_id = 19 and display_order is not null order by display_order",
            String::class.java,
        )

    /** 문구 목록이 1번 자리부터 순서대로 올라갔을 때의 [activeSet] 표기. */
    private fun positioned(contents: List<String>): List<String> = contents.mapIndexed { index, content -> "${index + 1} $content" }

    /**
     * [action] 을 READ_COMMITTED 트랜잭션 안에서 실행한 뒤 커밋하지 않고 멈춰 둔다.
     * 서비스 메서드는 이 바깥 트랜잭션에 참여하므로, 서비스가 잡은 잠금이 [HeldTransaction.commit] 까지 유지된다.
     */
    private fun <T : Any> holdOpen(action: () -> T): HeldTransaction<T> = holdOpen(action) { it }

    /**
     * [action] 을 실행한 뒤 멈춰 두었다가, [HeldTransaction.commit] 이 불리면 같은 트랜잭션에서 [beforeCommit] 을 마저
     * 실행하고 커밋한다. 한 트랜잭션의 두 단계 사이에 다른 요청을 끼워 넣을 때 쓴다.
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
     * 요청이 끝나지 않았고 이 스키마의 [table] 행 잠금을 기다리고 있음을 확인한다.
     * 시간만 재면 단순히 느린 요청과 구분되지 않으므로 InnoDB 가 보고하는 잠금 대기를 직접 본다.
     * 어느 테이블에서 기다리는지까지 보므로, 메뉴 행 잠금을 기대한 요청이 다른 잠금에서 멈춘 경우와 구분된다.
     */
    private fun assertWaitingForLock(
        request: Future<*>,
        description: String,
        table: String = MEMBERS,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (lockWaiters(table) < 1 && !request.isDone && System.nanoTime() < deadline) {
            Thread.sleep(20)
        }
        assertThat(request.isDone).describedAs("$description 요청은 앞 트랜잭션이 끝날 때까지 끝나면 안 된다").isFalse()
        assertThat(lockWaiters(table)).describedAs("$description 요청이 $table 행 잠금 대기 중").isGreaterThanOrEqualTo(1)
        // 잠금 대기에 들어간 뒤에도 잠시 그대로인지 한 번 더 본다.
        Thread.sleep(LOCK_HOLD_PROOF_MILLIS)
        assertThat(request.isDone).describedAs("$description 요청은 잠금이 풀리기 전에 끝나면 안 된다").isFalse()
    }

    /** 이 스키마의 [table] 테이블 잠금을 기다리는 요청 수. */
    private fun lockWaiters(table: String): Int =
        fixture.count(
            "select count(*) from performance_schema.data_lock_waits w " +
                "join performance_schema.data_locks l on l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID " +
                "where l.OBJECT_SCHEMA = database() and l.OBJECT_NAME = ?",
            table,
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
        /** 2026-12-29(화) 12:00 KST */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val ORGANIZER_A = 90L
        private const val ORGANIZER_B = 91L
        private const val THREADS = 8
        private const val RACE_ROUNDS = 20
        private const val PURGE_ROUNDS = 20
        private const val WAIT_SECONDS = 30L
        private const val LOCK_HOLD_PROOF_MILLIS = 300L

        private const val DONE = "DONE"
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val MEMBER_GONE = "MEMBER-404-04"
        private const val MENU_NOT_FOUND = "COFFEE_CHAT_TALK_MENU-404-01"

        private const val MEMBERS = "members"
        private const val MENUS = "coffee_chat_talk_menus"
        private const val COHORTS = "cohorts"

        /** setUp 이 넣는 세트와, 그 메뉴를 모두 내리는 다른 세트. */
        private val BASE_SET = (1..9).map { "메뉴$it" }
        private val OTHER_SET = (1..9).map { "다른 메뉴$it" }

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
            CoffeeChatTalkMenuMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
