package core.it.coffeeChat.talkMenu

import core.application.authorization.application.service.RoleQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuManagerVerifier.Companion.MANAGE_PERMISSION
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.MutableClock
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.NEXT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.talkMenu.CoffeeChatTalkMenuMySqlFixture.Companion.TALK_MENU_SQL
import core.it.coffeeChat.talkMenu.CoffeeChatTalkMenuMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
import core.it.support.DeploymentSqlSchema
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 커피챗 토크 메뉴의 등록·교체, 약속별 조회, 선택·해제, 회원 영구 삭제를 실제 MySQL 에서 검증한다.
 * 토크 메뉴·선택 기록·신청·회차 테이블은 배포 SQL(db/pending)의 DDL 로 다시 만든 것이다.
 *
 * Fake 로는 볼 수 없는 것
 * - 배포 DDL 의 유니크·외래키(RESTRICT)·CHECK 가 실제로 걸리는지, 엔티티(jOOQ 코드)와 컬럼이 일치하는지
 * - 같은 선택을 반복해도 유니크 키 오류 없이 한 건으로 남고 트랜잭션이 깨지지 않는지
 * - 세트 교체가 (기수, 자리) 유니크에 걸리지 않고 한 트랜잭션에서 끝나며 메뉴 행과 선택 기록을 지우지 않는지
 * - 운영진 권한 재확인이 실제 기수 소속·역할·활동 상태·권한 테이블로 판정되는지
 * - 회원 영구 삭제가 외래키에 막히지 않고 그 회원의 신청에 딸린 선택 기록만 지우는지
 *
 * 동시 요청의 순서와 교착은 [CoffeeChatTalkMenuConcurrencyMySqlIntegrationTest] 가 본다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatTalkMenuMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatTalkMenuMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatTalkMenuCommandService

    @Autowired lateinit var queryService: CoffeeChatTalkMenuQueryService

    @Autowired lateinit var selectionService: CoffeeChatTalkMenuSelectionService

    @Autowired lateinit var roleQueryService: RoleQueryService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var menuPort: CoffeeChatTalkMenuPersistencePort

    @Autowired lateinit var selectionPort: CoffeeChatTalkMenuSelectionPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatTalkMenuMySqlFixture

    private val requester = MemberId(1)
    private val receiver = MemberId(2)
    private val organizer = MemberId(ORGANIZER)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatTalkMenuMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..5L).forEach { fixture.deeper(it) }
        fixture.organizer(ORGANIZER)
    }

    // ---------- 스키마 ----------

    @Test
    fun `테스트 스키마의 토크 메뉴 테이블은 배포 DDL 의 외래키와 유니크와 CHECK 를 갖는다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.CONSTRAINT_NAME, rc.TABLE_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')",
            )
        assertThat(foreignKeys.map { row -> listOf("CONSTRAINT_NAME", "TABLE_NAME", "REFERENCED_TABLE_NAME").map { row[it].toString() } })
            .containsExactlyInAnyOrder(
                listOf("fk_coffee_chat_talk_menu_selections_request", "coffee_chat_talk_menu_selections", "coffee_chat_requests"),
                listOf("fk_coffee_chat_talk_menu_selections_menu", "coffee_chat_talk_menu_selections", "coffee_chat_talk_menus"),
            )
        // 신청·회차와 같이 CASCADE 가 아니다. 선택 기록이 남은 신청과 메뉴는 지워지지 않는다.
        assertThat(foreignKeys.map { it["DELETE_RULE"].toString() }).doesNotContain("CASCADE").hasSize(2)

        val uniqueIndexes =
            jdbc.queryForList(
                "select concat(INDEX_NAME, '(', group_concat(COLUMN_NAME order by SEQ_IN_INDEX), ')') " +
                    "from information_schema.STATISTICS where TABLE_SCHEMA = database() and NON_UNIQUE = 0 " +
                    "and TABLE_NAME in ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections') " +
                    "and INDEX_NAME <> 'PRIMARY' group by TABLE_NAME, INDEX_NAME",
                String::class.java,
            )
        assertThat(uniqueIndexes)
            .containsExactlyInAnyOrder(
                "uk_coffee_chat_talk_menus_cohort_order(cohort_id,display_order)",
                "uk_coffee_chat_talk_menu_selections_request_member_menu" +
                    "(coffee_chat_request_id,member_id,coffee_chat_talk_menu_id)",
            )
        val checks =
            jdbc.queryForList(
                "select tc.CONSTRAINT_NAME from information_schema.TABLE_CONSTRAINTS tc " +
                    "where tc.CONSTRAINT_SCHEMA = database() and tc.CONSTRAINT_TYPE = 'CHECK' and tc.ENFORCED = 'YES' " +
                    "and tc.TABLE_NAME in ('coffee_chat_talk_menus', 'coffee_chat_talk_menu_selections')",
                String::class.java,
            )
        assertThat(checks).containsExactly("chk_coffee_chat_talk_menus_order")
    }

    @Test
    fun `배포 SQL 의 VERIFY 조회 결과가 스크립트에 적어 둔 기대값과 같다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        fixture.selection(requestId, 1, menus[0])

        val (tables, columns, indexes, foreignKeys, checks, nonParty) = DeploymentSqlSchema.verify(jdbc, TALK_MENU_SQL).toSix()

        assertThat(tables.map { it["TABLE_NAME"] })
            .containsExactly("coffee_chat_talk_menu_selections", "coffee_chat_talk_menus")
        val columnsByTable = columns.groupBy({ it["TABLE_NAME"].toString() }) { it }
        assertThat(columnsByTable.getValue("coffee_chat_talk_menu_selections").map { it["COLUMN_NAME"] to it["IS_NULLABLE"] })
            .containsExactly(
                "coffee_chat_talk_menu_selection_id" to "NO",
                "coffee_chat_request_id" to "NO",
                "member_id" to "NO",
                "coffee_chat_talk_menu_id" to "NO",
                "created_at" to "NO",
            )
        assertThat(
            columnsByTable.getValue("coffee_chat_talk_menus").map {
                Triple(it["COLUMN_NAME"], it["COLUMN_TYPE"].toString().lowercase(), it["IS_NULLABLE"])
            },
        ).containsExactly(
            Triple("coffee_chat_talk_menu_id", "bigint", "NO"),
            Triple("cohort_id", "bigint", "NO"),
            Triple("content", "varchar(100)", "NO"),
            Triple("display_order", "int", "YES"),
            Triple("created_at", "datetime(6)", "NO"),
            Triple("updated_at", "datetime(6)", "NO"),
        )
        assertThat(indexes.map { "${it["INDEX_NAME"]} ${it["NON_UNIQUE"]} ${it["index_columns"]}" })
            .containsExactlyInAnyOrder(
                "PRIMARY 0 coffee_chat_talk_menu_selection_id",
                "idx_coffee_chat_talk_menu_selections_menu 1 coffee_chat_talk_menu_id",
                "uk_coffee_chat_talk_menu_selections_request_member_menu 0 " +
                    "coffee_chat_request_id,member_id,coffee_chat_talk_menu_id",
                "PRIMARY 0 coffee_chat_talk_menu_id",
                "uk_coffee_chat_talk_menus_cohort_order 0 cohort_id,display_order",
            )
        assertThat(
            foreignKeys.map {
                "${it["CONSTRAINT_NAME"]} ${it["COLUMN_NAME"]} ${it["REFERENCED_TABLE_NAME"]}.${it["REFERENCED_COLUMN_NAME"]}"
            },
        ).containsExactly(
            "fk_coffee_chat_talk_menu_selections_menu coffee_chat_talk_menu_id " +
                "coffee_chat_talk_menus.coffee_chat_talk_menu_id",
            "fk_coffee_chat_talk_menu_selections_request coffee_chat_request_id " +
                "coffee_chat_requests.coffee_chat_request_id",
        )
        assertThat(foreignKeys.map { it["DELETE_RULE"].toString() }).allMatch { it == "NO ACTION" || it == "RESTRICT" }
        assertThat(checks.map { "${it["CONSTRAINT_NAME"]} ${it["ENFORCED"]}" })
            .containsExactly("chk_coffee_chat_talk_menus_order YES")
        assertThat(checks.single()["CHECK_CLAUSE"].toString()).contains("display_order").contains(">= 1")
        assertThat(nonParty.single().values.single().toString()).isEqualTo("0")
    }

    @Test
    fun `배포 SQL 을 다시 실행해도 구조와 데이터가 그대로다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        fixture.selection(requestId, 1, menus[0])
        val before = DeploymentSqlSchema.verify(jdbc, TALK_MENU_SQL)

        fixture.reapplyDeploymentSql()

        assertThat(DeploymentSqlSchema.verify(jdbc, TALK_MENU_SQL)).isEqualTo(before)
        assertThat(fixture.menuCount()).isEqualTo(9)
        assertThat(fixture.selectionCount()).isEqualTo(1)
    }

    @Test
    fun `같은 약속과 참여자와 메뉴의 선택 기록은 유니크 키가 한 건으로 막는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        fixture.selection(requestId, 1, menus[0])

        assertThatThrownBy { fixture.selection(requestId, 1, menus[0]) }.isInstanceOf(DuplicateKeyException::class.java)

        // 참여자가 다르거나 메뉴가 다르면 다른 기록이다.
        fixture.selection(requestId, 2, menus[0])
        fixture.selection(requestId, 1, menus[1])
        assertThat(fixture.selectionCount()).isEqualTo(3)
    }

    @Test
    fun `선택 기록은 있는 신청과 있는 메뉴만 가리킬 수 있고 기록이 남은 신청과 메뉴는 지워지지 않는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)

        assertThatThrownBy { fixture.selection(requestId + 100, 1, menus[0]) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { fixture.selection(requestId, 1, menus.max() + 100) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        fixture.selection(requestId, 1, menus[0])
        // 회차만 지우고 신청을 지우려 해도 선택 기록의 외래키가 막는다(CASCADE 가 아니다).
        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                jdbc.update("delete from coffee_chat_request_rounds where coffee_chat_request_id = ?", requestId)
                jdbc.update("delete from coffee_chat_requests where coffee_chat_request_id = ?", requestId)
            }
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { jdbc.update("delete from coffee_chat_talk_menus where coffee_chat_talk_menu_id = ?", menus[0]) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(fixture.requests.requestCount()).isEqualTo(1)
        assertThat(fixture.requests.roundCount()).isEqualTo(1)
        assertThat(fixture.menuCount()).isEqualTo(9)
        assertThat(fixture.selectionCount()).isEqualTo(1)
    }

    @Test
    fun `한 기수의 한 자리에는 메뉴가 하나만 올라가고 내려간 메뉴는 여러 개 남을 수 있다`() {
        fixture.menu(CURRENT_COHORT, "첫째", 1)

        assertThatThrownBy { fixture.menu(CURRENT_COHORT, "둘째", 1) }.isInstanceOf(DuplicateKeyException::class.java)
        assertThatThrownBy { fixture.menu(CURRENT_COHORT, "0번 자리", 0) }
            .isInstanceOf(DataAccessException::class.java)
            .hasMessageContaining("chk_coffee_chat_talk_menus_order")
        assertThatThrownBy { fixture.menu(CURRENT_COHORT, "가".repeat(101), 2) }
            .isInstanceOf(DataAccessException::class.java)
            .hasMessageContaining("Data too long")

        // 다른 기수의 같은 자리, 같은 기수의 내려간 메뉴 여러 개는 된다. 문구에는 유니크가 없다.
        fixture.menu(PREVIOUS_COHORT, "첫째", 1)
        fixture.menu(CURRENT_COHORT, "내려간 메뉴", null)
        fixture.menu(CURRENT_COHORT, "내려간 메뉴", null)
        fixture.menu(CURRENT_COHORT, "첫째", null)
        assertThat(fixture.menuCount()).isEqualTo(5)
    }

    @Test
    fun `저장소의 쓰기와 메뉴 잠금 조회는 트랜잭션 없이는 실행되지 않는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)

        // 서비스 밖에서 저장소를 직접 불러 회원 행 잠금 없이 기록을 바꾸는 경로를 막는다.
        assertThatThrownBy {
            selectionPort.select(CoffeeChatRequestId(requestId), requester, CoffeeChatTalkMenuId(menus[0]), NOW)
        }.isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy {
            selectionPort.deselect(CoffeeChatRequestId(requestId), requester, CoffeeChatTalkMenuId(menus[0]))
        }.isInstanceOf(IllegalTransactionStateException::class.java)
        // 잠금 조회는 트랜잭션 밖에서 부르면 잠금이 바로 풀려 판정과 저장 사이를 지키지 못한다.
        assertThatThrownBy { menuPort.lockById(CoffeeChatTalkMenuId(menus[0])) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy { menuPort.retireAll(CohortId(CURRENT_COHORT), NOW) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy { menuPort.place(CoffeeChatTalkMenuId(menus[0]), 1, NOW) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy { menuPort.add(CohortId(CURRENT_COHORT), "새 메뉴", 1, NOW) }
            .isInstanceOf(IllegalTransactionStateException::class.java)

        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.menuRows()).hasSize(9)
    }

    // ---------- 운영진의 세트 등록·교체 ----------

    @Test
    fun `운영진이 세트를 등록하면 현재 기수에 9행이 자리 순서대로 UTC 시각으로 저장된다`() {
        clock.now = Instant.parse("2026-12-29T03:00:00.123456789Z")

        val response = commandService.replaceMenus(organizer, CONTENTS)

        assertThat(response.cohortId).isEqualTo(CURRENT_COHORT)
        assertThat(response.menus.map { it.content }).containsExactlyElementsOf(CONTENTS)
        assertThat(response.menus.map { it.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(fixture.menuRows())
            .containsExactlyElementsOf(response.menus.map { "${it.menuId} ${it.displayOrder} ${it.content}" })
        // DATETIME(6) 에 UTC 벽시계 값으로, 마이크로초 아래는 버리고 저장한다.
        assertThat(
            jdbc.queryForList(
                "select distinct concat(date_format(created_at, '%Y-%m-%d %H:%i:%s.%f'), ' ', " +
                    "date_format(updated_at, '%Y-%m-%d %H:%i:%s.%f')) from coffee_chat_talk_menus",
                String::class.java,
            ),
        ).containsExactly("2026-12-29 03:00:00.123456 2026-12-29 03:00:00.123456")
        assertThat(queryService.getManagementMenus(organizer)).isEqualTo(response)
    }

    @Test
    fun `이모지 100자 문구도 그대로 저장되고 대소문자만 다른 문구는 서로 다른 메뉴다`() {
        val emoji = "☕".repeat(50) + "😀".repeat(50)
        val contents = listOf(emoji, "Coffee", "coffee", "COFFEE") + CONTENTS.drop(4)

        val response = commandService.replaceMenus(organizer, contents)

        assertThat(response.menus.map { it.content }).containsExactlyElementsOf(contents)
        assertThat(queryService.getManagementMenus(organizer).menus.first().content).isEqualTo(emoji)
        assertThat(response.menus.map { it.menuId }).doesNotHaveDuplicates()

        // 대소문자를 바꾼 문구는 같은 메뉴로 다시 쓰지 않는다(콜레이션이 아니라 글자 그대로 비교한다).
        val changed = commandService.replaceMenus(organizer, listOf(emoji, "coffee", "Coffee", "cOFFEE") + CONTENTS.drop(4))

        assertThat(changed.menus[1].menuId).isEqualTo(response.menus[2].menuId)
        assertThat(changed.menus[2].menuId).isEqualTo(response.menus[1].menuId)
        assertThat(changed.menus[3].menuId).isNotIn(response.menus.map { it.menuId })
        assertThat(fixture.menuCount()).isEqualTo(10)
    }

    @Test
    fun `지금 세트와 같은 요청은 어떤 행도 바꾸지 않는다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)
        clock.now = NOW.plusSeconds(3600)

        val second = commandService.replaceMenus(organizer, CONTENTS)

        assertThat(second).isEqualTo(first)
        assertThat(fixture.menuCount()).isEqualTo(9)
        assertThat(fixture.menuCount("updated_at <> created_at")).isZero()
    }

    @Test
    fun `순서를 바꾸면 메뉴 ID 가 그대로이고 참여자의 선택이 새 자리로 따라간다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, first.menus[0].menuId)
        select(requester, requestId, first.menus[1].menuId)
        select(receiver, requestId, first.menus[8].menuId)
        val selectionsBefore = fixture.selectionRows()

        val second = commandService.replaceMenus(organizer, CONTENTS.reversed())

        assertThat(second.menus.map { it.menuId }).containsExactlyElementsOf(first.menus.map { it.menuId }.reversed())
        assertThat(second.menus.map { it.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(fixture.menuCount()).isEqualTo(9)
        assertThat(fixture.selectionRows()).isEqualTo(selectionsBefore)
        val board = board(requester, requestId)
        assertThat(board.menus.filter { it.selected }.map { it.displayOrder to it.content })
            .containsExactly(8 to CONTENTS[1], 9 to CONTENTS[0])
        assertThat(board.selectedCount).isEqualTo(2)
        assertThat(board(receiver, requestId).menus.filter { it.selected }.map { it.displayOrder }).containsExactly(1)
    }

    @Test
    fun `문구를 고쳐도 이전 메뉴 행과 선택 기록은 남고 되돌리면 그 기록이 다시 세어진다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)
        val requestId = fixture.appointment(1, 2)
        first.menus.forEach { select(requester, requestId, it.menuId) }
        select(receiver, requestId, first.menus[0].menuId)
        assertThat(board(requester, requestId).completed).isTrue()
        val selectionsBefore = fixture.selectionRows()
        clock.now = NOW.plusSeconds(60)

        val changed = commandService.replaceMenus(organizer, listOf("고친 문구") + CONTENTS.drop(1))

        // 고친 자리만 새 메뉴다. 이전 메뉴는 행이 남고 자리만 비운다.
        assertThat(changed.menus.first().menuId).isNotIn(first.menus.map { it.menuId })
        assertThat(changed.menus.drop(1)).isEqualTo(first.menus.drop(1))
        assertThat(fixture.menuRows()).hasSize(10).contains("${first.menus[0].menuId} null ${CONTENTS[0]}")
        assertThat(fixture.selectionRows()).isEqualTo(selectionsBefore)
        val afterChange = board(requester, requestId)
        assertThat(afterChange.menus.first().content).isEqualTo("고친 문구")
        assertThat(afterChange.menus.first().selected).isFalse()
        assertThat(afterChange.selectedCount).isEqualTo(8)
        assertThat(afterChange.totalCount).isEqualTo(9)
        assertThat(afterChange.completed).isFalse()
        assertThat(board(receiver, requestId).selectedCount).isZero()
        // 내려간 메뉴는 더 고르거나 풀 수 없다. 기록은 그대로 남는다.
        assertCode("COFFEE_CHAT_TALK_MENU-404-01") { select(requester, requestId, first.menus[0].menuId, false) }
        assertThat(fixture.selectionRows()).isEqualTo(selectionsBefore)

        val restored = commandService.replaceMenus(organizer, CONTENTS)

        assertThat(restored).isEqualTo(first)
        assertThat(fixture.menuRows()).hasSize(10).anyMatch { it.endsWith(" null 고친 문구") }
        assertThat(fixture.selectionRows()).isEqualTo(selectionsBefore)
        assertThat(board(requester, requestId).completed).isTrue()
        assertThat(board(receiver, requestId).selectedCount).isEqualTo(1)
    }

    @Test
    fun `세트가 통째로 바뀌어도 이전 세트의 메뉴와 선택 기록은 한 건도 지워지지 않는다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)
        val requestId = fixture.appointment(1, 2)
        first.menus.take(5).forEach { select(requester, requestId, it.menuId) }

        val second = commandService.replaceMenus(organizer, (1..9).map { "새 메뉴$it" })

        assertThat(second.menus.map { it.menuId }).doesNotContainAnyElementsOf(first.menus.map { it.menuId })
        assertThat(fixture.menuCount()).isEqualTo(18)
        assertThat(fixture.menuCount("display_order is null")).isEqualTo(9)
        assertThat(fixture.selectionCount()).isEqualTo(5)
        assertThat(fixture.orphanRows()).isZero()
        val board = board(requester, requestId)
        assertThat(board.menus.map { it.content }).containsExactlyElementsOf((1..9).map { "새 메뉴$it" })
        assertThat(board.selectedCount).isZero()
    }

    @Test
    fun `입력이 틀린 교체는 기존 세트를 그대로 둔다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)

        assertCode("COFFEE_CHAT_TALK_MENU-400-01") { commandService.replaceMenus(organizer, CONTENTS.take(8)) }
        assertCode("COFFEE_CHAT_TALK_MENU-400-02") { commandService.replaceMenus(organizer, CONTENTS.dropLast(1) + " ") }
        assertCode("COFFEE_CHAT_TALK_MENU-400-03") { commandService.replaceMenus(organizer, CONTENTS.dropLast(1) + CONTENTS[0]) }

        assertThat(queryService.getManagementMenus(organizer)).isEqualTo(first)
        assertThat(fixture.menuCount()).isEqualTo(9)
    }

    @Test
    fun `교체 도중 실패하면 내린 메뉴까지 모두 되돌아간다`() {
        val first = commandService.replaceMenus(organizer, CONTENTS)
        val rowsBefore = fixture.menuRows()

        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                commandService.replaceMenus(organizer, (1..9).map { "새 메뉴$it" })
                assertThat(fixture.menuCount()).isEqualTo(18)
                throw IllegalStateException("교체 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.menuRows()).isEqualTo(rowsBefore)
        assertThat(queryService.getManagementMenus(organizer)).isEqualTo(first)
    }

    @Test
    fun `현재 기수 운영 권한이 없는 회원은 세트를 등록하거나 조회할 수 없다`() {
        // 5: 현재 기수 디퍼, 6: 이전 기수 운영진(현재 기수 소속 없음), 7: 현재 기수 운영진이지만 활동 정지
        fixture.requests.deepers.member(6, "SERVER")
        fixture.requests.deepers.join(6, PREVIOUS_COHORT, roleId = ORGANIZER_ROLE)
        fixture.requests.deepers.member(7, "SERVER")
        fixture.requests.deepers.join(7, CURRENT_COHORT, roleId = ORGANIZER_ROLE, activity = "SUSPENDED")

        listOf(5L, 6L, 7L, 404L).forEach { memberId ->
            assertCode("GLOBAL-403-01") { commandService.replaceMenus(MemberId(memberId), CONTENTS) }
            assertCode("GLOBAL-403-01") { queryService.getManagementMenus(MemberId(memberId)) }
        }
        assertThat(fixture.menuCount()).isZero()
    }

    @Test
    fun `활성 기수가 없으면 번호가 가장 큰 기수의 활동 운영진과 전역 MASTER 만 권한 검사를 통과해 404 를 받는다`() {
        val deepers = fixture.requests.deepers
        deepers.member(8, "SERVER")
        deepers.join(8, PREVIOUS_COHORT, roleId = ORGANIZER_ROLE)
        deepers.member(9, "SERVER")
        deepers.join(9, CURRENT_COHORT, roleId = ORGANIZER_ROLE, activity = "SUSPENDED")
        // 기수 소속이 없는 전역 MASTER.
        deepers.member(10, "SERVER")
        jdbc.update("insert into roles (role_id, name) values (4, 'MASTER')")
        jdbc.update("insert into role_permissions (role_id, permission_id, granted_at) values (4, 1, now(6))")
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (10, 4, null, now(6))")
        commandService.replaceMenus(organizer, CONTENTS)
        val before = fixture.menuRows()
        jdbc.update("update cohorts set is_active = false")

        // 토큰의 권한은 활성 기수가 없으면 번호가 가장 큰 기수로 계산한다. 관리 API 의 권한 검사가 보는 값이다.
        val allowed = listOf(organizer, MemberId(10))
        assertThat(allowed).allSatisfy { assertThat(permissionsOf(it)).contains(MANAGE_PERMISSION) }
        // 이전 기수 운영진, 활동이 정지된 운영진, 디퍼는 권한 검사에서 403 으로 끝난다.
        assertThat(listOf(MemberId(8), MemberId(9), requester)).allSatisfy {
            assertThat(permissionsOf(it)).doesNotContain(MANAGE_PERMISSION)
        }

        // 권한 검사를 통과해도 활성 기수를 대신할 기수를 고르지 않는다. 조회도 교체도 되지 않는다.
        allowed.forEach { member ->
            assertCode("COHORT-404-1") { queryService.getManagementMenus(member) }
            assertCode("COHORT-404-1") { commandService.replaceMenus(member, CONTENTS.reversed()) }
        }
        assertThat(fixture.menuRows()).isEqualTo(before)
    }

    @Test
    fun `활성 기수가 바뀌면 새 기수의 세트는 따로이고 이전 기수의 약속은 이전 세트를 쓴다`() {
        val previous = commandService.replaceMenus(organizer, CONTENTS)
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, previous.menus[0].menuId)
        fixture.requests.deepers.cohort(NEXT_COHORT, "20", active = false)
        fixture.requests.deepers.activateCohort(NEXT_COHORT)
        fixture.requests.deepers.member(8, "SERVER")
        fixture.requests.deepers.join(8, NEXT_COHORT, roleId = ORGANIZER_ROLE)

        // 이전 기수 운영진은 더 관리할 수 없고, 새 기수 운영진의 세트는 비어 있다.
        assertCode("GLOBAL-403-01") { commandService.replaceMenus(organizer, CONTENTS.reversed()) }
        assertThat(queryService.getManagementMenus(MemberId(8)).menus).isEmpty()
        val next = commandService.replaceMenus(MemberId(8), CONTENTS)

        assertThat(next.cohortId).isEqualTo(NEXT_COHORT)
        assertThat(next.menus.map { it.menuId }).doesNotContainAnyElementsOf(previous.menus.map { it.menuId })
        // 같은 문구라도 기수가 다르면 다른 메뉴다. 19기 약속은 19기 메뉴만 보이고 고를 수 있다.
        val board = board(requester, requestId)
        assertThat(board.menus.map { it.menuId }).containsExactlyElementsOf(previous.menus.map { it.menuId })
        assertThat(board.selectedCount).isEqualTo(1)
        assertCode("COFFEE_CHAT_TALK_MENU-404-01") { select(requester, requestId, next.menus[0].menuId) }
        assertThat(select(requester, requestId, previous.menus[1].menuId).selectedCount).isEqualTo(2)
    }

    @Test
    fun `메뉴가 남아 있는 기수는 내려간 메뉴뿐이어도 참조가 있는 기수다`() {
        fixture.requests.deepers.cohort(NEXT_COHORT, "20", active = false)
        assertThat(cohorts.hasAnyReference(CohortId(NEXT_COHORT))).isFalse()

        fixture.menu(NEXT_COHORT, "내려간 메뉴", null)

        assertThat(cohorts.hasAnyReference(CohortId(NEXT_COHORT))).isTrue()
    }

    // ---------- 약속별 조회와 선택·해제 ----------

    @Test
    fun `메뉴를 고르면 기록이 한 건 생기고 같은 요청을 반복해도 한 건이며 처음 고른 시각이 남는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        clock.now = Instant.parse("2026-12-29T03:00:00.123456789Z")

        val first = select(requester, requestId, menus[2])
        clock.now = NOW.plusSeconds(3600)
        val again = (1..3).map { select(requester, requestId, menus[2]) }

        assertThat(first.menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[2])
        assertThat(first.selectedCount).isEqualTo(1)
        assertThat(again).allSatisfy { assertThat(it).isEqualTo(first) }
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[2]}")
        assertThat(
            jdbc.queryForObject(
                "select date_format(created_at, '%Y-%m-%d %H:%i:%s.%f') from coffee_chat_talk_menu_selections",
                String::class.java,
            ),
        ).isEqualTo("2026-12-29 03:00:00.123456")
        assertThat(board(requester, requestId)).isEqualTo(first)
    }

    @Test
    fun `고른 메뉴를 풀면 기록이 지워지고 반복해서 풀어도 성공한다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, menus[0])
        select(requester, requestId, menus[1])

        val boards = (1..3).map { select(requester, requestId, menus[0], false) }

        assertThat(boards).allSatisfy { assertThat(it.selectedCount).isEqualTo(1) }
        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[1]}")
        // 풀었다가 다시 고를 수 있다.
        assertThat(select(requester, requestId, menus[0]).selectedCount).isEqualTo(2)
        assertThat(fixture.selectionCount()).isEqualTo(2)
    }

    @Test
    fun `같은 트랜잭션에서 같은 메뉴를 다시 골라도 트랜잭션이 깨지지 않는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)

        // 중복 키 오류로 바깥 트랜잭션이 롤백 전용이 되면 커밋에서 UnexpectedRollbackException 이 난다.
        readCommitted().executeWithoutResult {
            select(requester, requestId, menus[0])
            select(requester, requestId, menus[0])
            select(requester, requestId, menus[1])
        }

        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}", "$requestId 1 ${menus[1]}")
    }

    @Test
    fun `선택은 참여자마다 따로 저장되고 9개를 모두 고른 사람만 완료다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)

        menus.forEach { select(requester, requestId, it) }
        select(receiver, requestId, menus[0])
        select(receiver, requestId, menus[0], false)
        select(receiver, requestId, menus[4])

        val mine = board(requester, requestId)
        val theirs = board(receiver, requestId)
        assertThat(mine.selectedCount).isEqualTo(9)
        assertThat(mine.completed).isTrue()
        assertThat(theirs.menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[4])
        assertThat(theirs.selectedCount).isEqualTo(1)
        assertThat(theirs.completed).isFalse()
        assertThat(fixture.selectionCount("member_id = 1")).isEqualTo(9)
        assertThat(fixture.selectionCount("member_id = 2")).isEqualTo(1)
    }

    @Test
    fun `같은 두 사람의 다른 약속과 다른 사람과의 약속의 선택은 섞이지 않는다`() {
        val menus = fixture.menuSet()
        val first = fixture.appointment(1, 2)
        val second = fixture.appointment(2, 1, requestedAt = NOW.minusSeconds(120))
        val withThird = fixture.appointment(1, 3)

        select(requester, first, menus[0])
        select(requester, withThird, menus[1])

        assertThat(board(requester, first).menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[0])
        assertThat(board(requester, second).selectedCount).isZero()
        assertThat(board(requester, withThird).menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[1])
        assertThat(board(MemberId(3), withThird).selectedCount).isZero()
    }

    @Test
    fun `당사자가 아닌 회원은 조회도 선택도 해제도 할 수 없고 없는 신청과 같은 오류다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, menus[0])

        listOf(MemberId(3), organizer).forEach { stranger ->
            assertCode("COFFEE_CHAT_REQUEST-404-02") { board(stranger, requestId) }
            assertCode("COFFEE_CHAT_REQUEST-404-02") { select(stranger, requestId, menus[1]) }
            assertCode("COFFEE_CHAT_REQUEST-404-02") { select(stranger, requestId, menus[0], false) }
        }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { board(requester, requestId + 100) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { select(requester, requestId + 100, menus[0]) }

        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
    }

    @Test
    fun `다른 기수의 메뉴와 내려간 메뉴와 없는 메뉴는 고를 수 없다`() {
        val menus = fixture.menuSet()
        val previousMenus = fixture.menuSet(PREVIOUS_COHORT, prefix = "지난 메뉴")
        val retired = fixture.menu(CURRENT_COHORT, "내려간 메뉴", null)
        val requestId = fixture.appointment(1, 2)

        listOf(previousMenus[0], retired, menus.max() + 1_000).forEach { menuId ->
            assertCode("COFFEE_CHAT_TALK_MENU-404-01") { select(requester, requestId, menuId) }
            assertCode("COFFEE_CHAT_TALK_MENU-404-01") { select(requester, requestId, menuId, false) }
        }
        assertThat(fixture.selectionCount()).isZero()
    }

    @Test
    fun `이전 기수에 만들어진 약속은 그 기수의 세트를 보고 그 기수의 메뉴만 고른다`() {
        val menus = fixture.menuSet()
        val previousMenus = fixture.menuSet(PREVIOUS_COHORT, prefix = "지난 메뉴")
        val previous = fixture.appointment(1, 2, cohortId = PREVIOUS_COHORT)

        assertThat(board(requester, previous).menus.map { it.menuId }).containsExactlyElementsOf(previousMenus)
        assertCode("COFFEE_CHAT_TALK_MENU-404-01") { select(requester, previous, menus[0]) }
        assertThat(select(requester, previous, previousMenus[0]).selectedCount).isEqualTo(1)
        assertThat(fixture.selectionRows()).containsExactly("$previous 1 ${previousMenus[0]}")
    }

    @Test
    fun `세트를 등록하지 않은 기수의 약속은 빈 메뉴판이다`() {
        val requestId = fixture.appointment(1, 2)

        val board = board(requester, requestId)

        assertThat(board.menus).isEmpty()
        assertThat(board.totalCount).isZero()
        assertThat(board.completed).isFalse()
    }

    @Test
    fun `확정되지 않은 신청은 조회도 선택도 해제도 409 다`() {
        val menus = fixture.menuSet()

        listOf("PENDING", "REJECTED", "EXPIRED", "WITHDRAWN").forEachIndexed { index, status ->
            val requestId = fixture.appointment(1, 2, status = status, requestedAt = NOW.minusSeconds(600L + index))

            listOf(requester, receiver).forEach { member ->
                assertCode("COFFEE_CHAT_TALK_MENU-409-01") { board(member, requestId) }
                assertCode("COFFEE_CHAT_TALK_MENU-409-01") { select(member, requestId, menus[0]) }
                assertCode("COFFEE_CHAT_TALK_MENU-409-01") { select(member, requestId, menus[0], false) }
            }
        }
        assertThat(fixture.selectionCount()).isZero()
    }

    @Test
    fun `확정이 풀린 신청에는 남아 있던 선택 기록을 풀 수도 없다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, menus[0])
        fixture.requests.changeStatus(requestId, "WITHDRAWN", NOW)

        assertCode("COFFEE_CHAT_TALK_MENU-409-01") { select(requester, requestId, menus[0], false) }

        assertThat(fixture.selectionCount()).isEqualTo(1)
    }

    @Test
    fun `탈퇴한 회원의 요청은 아무것도 바꾸지 않고 상대는 계속 쓸 수 있다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, menus[0])
        fixture.requests.markWithdrawn(1, NOW)

        assertCode("MEMBER-404-04") { select(requester, requestId, menus[1]) }
        assertCode("MEMBER-404-04") { select(requester, requestId, menus[0], false) }

        assertThat(fixture.selectionRows()).containsExactly("$requestId 1 ${menus[0]}")
        assertThat(select(receiver, requestId, menus[1]).selectedCount).isEqualTo(1)
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `회원을 영구 삭제하면 그 회원의 약속에 남은 두 참여자의 선택 기록이 지워지고 다른 약속의 기록은 남는다`() {
        val menus = fixture.menuSet()
        val purgedSent = fixture.appointment(2, 1)
        val purgedReceived = fixture.appointment(3, 2)
        val unrelated = fixture.appointment(1, 3)
        val other = fixture.appointment(4, 5)
        select(MemberId(2), purgedSent, menus[0])
        select(MemberId(1), purgedSent, menus[1])
        select(MemberId(2), purgedReceived, menus[2])
        select(MemberId(3), purgedReceived, menus[3])
        select(MemberId(1), unrelated, menus[4])
        select(MemberId(3), unrelated, menus[5])
        select(MemberId(4), other, menus[6])
        assertThat(fixture.selectionCount()).isEqualTo(7)

        purgeService.purge(2, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.requests.requestCount("requester_member_id = 2 or receiver_member_id = 2")).isZero()
        assertThat(fixture.selectionCount("member_id = 2")).isZero()
        assertThat(fixture.selectionCount("coffee_chat_request_id in ($purgedSent, $purgedReceived)")).isZero()
        // 남은 회원끼리의 약속과 그 선택 기록은 그대로다.
        assertThat(fixture.selectionRows())
            .containsExactly("$unrelated 1 ${menus[4]}", "$unrelated 3 ${menus[5]}", "$other 4 ${menus[6]}")
        assertThat(fixture.requests.requestCount()).isEqualTo(2)
        assertThat(fixture.requests.roundCount()).isEqualTo(2)
        // 메뉴는 기수의 것이라 회원을 지워도 그대로다.
        assertThat(fixture.menuRows()).hasSize(9)
        assertThat(fixture.count("select count(*) from members")).isEqualTo(5)
        assertThat(fixture.orphanRows()).isZero()
        // 남은 회원은 남은 약속을 계속 쓴다. 지워진 약속은 없는 신청이다.
        assertThat(board(requester, unrelated).selectedCount).isEqualTo(1)
        assertThat(select(MemberId(3), unrelated, menus[0]).selectedCount).isEqualTo(2)
        assertCode("COFFEE_CHAT_REQUEST-404-02") { board(requester, purgedSent) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { select(MemberId(3), purgedReceived, menus[0]) }
    }

    @Test
    fun `내려간 메뉴를 고른 기록과 이전 기수 약속의 기록도 영구 삭제에서 함께 지워진다`() {
        val organizerMenus = commandService.replaceMenus(organizer, CONTENTS).menus
        val previousMenus = fixture.menuSet(PREVIOUS_COHORT, prefix = "지난 메뉴")
        val current = fixture.appointment(1, 2)
        val previous = fixture.appointment(2, 3, cohortId = PREVIOUS_COHORT)
        select(requester, current, organizerMenus[0].menuId)
        select(receiver, current, organizerMenus[0].menuId)
        select(receiver, previous, previousMenus[0])
        commandService.replaceMenus(organizer, listOf("고친 문구") + CONTENTS.drop(1))
        assertThat(fixture.selectionCount()).isEqualTo(3)

        purgeService.purge(2, PURGE_ACTOR)

        assertThat(fixture.selectionCount()).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.menuCount()).isEqualTo(19)
        assertThat(fixture.orphanRows()).isZero()
    }

    @Test
    fun `영구 삭제가 롤백되면 선택 기록과 신청이 모두 그대로 남는다`() {
        val menus = fixture.menuSet()
        val requestId = fixture.appointment(1, 2)
        select(requester, requestId, menus[0])
        select(receiver, requestId, menus[1])
        val before = fixture.selectionRows()

        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                purgeService.purge(2, PURGE_ACTOR)
                // 같은 트랜잭션 안에서는 지워진 것으로 보인다.
                assertThat(fixture.selectionCount()).isZero()
                throw IllegalStateException("삭제 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.selectionRows()).isEqualTo(before)
        assertThat(fixture.requests.requestCount()).isEqualTo(1)
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isEqualTo(1)
        assertThat(board(receiver, requestId).selectedCount).isEqualTo(1)
    }

    @Test
    fun `선택 기록이 없는 회원과 약속이 없는 회원도 영구 삭제된다`() {
        fixture.menuSet()
        fixture.appointment(1, 2)

        purgeService.purge(2, PURGE_ACTOR)
        purgeService.purge(5, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id in (2, 5)")).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    // ---------- 도우미 ----------

    private fun select(
        memberId: MemberId,
        requestId: Long,
        menuId: Long,
        selected: Boolean = true,
    ): CoffeeChatTalkMenuBoardResponse = selectionService.changeSelection(memberId, CoffeeChatRequestId(requestId), CoffeeChatTalkMenuId(menuId), selected)

    private fun permissionsOf(memberId: MemberId): List<String> = roleQueryService.getPermissionsByMemberId(memberId)

    private fun board(
        memberId: MemberId,
        requestId: Long,
    ): CoffeeChatTalkMenuBoardResponse = queryService.getBoard(memberId, CoffeeChatRequestId(requestId))

    private fun assertCode(
        expected: String,
        action: () -> Unit,
    ) {
        val thrown = catchThrowable { action() }
        assertThat(thrown).describedAs(expected).isInstanceOf(BusinessException::class.java)
        assertThat((thrown as BusinessException).getCode().getCode()).isEqualTo(expected)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun <T> List<T>.toSix(): Six<T> {
        check(size == 6) { "VERIFY 조회는 6개여야 합니다: $size" }
        return Six(this[0], this[1], this[2], this[3], this[4], this[5])
    }

    private data class Six<T>(
        val first: T,
        val second: T,
        val third: T,
        val fourth: T,
        val fifth: T,
        val sixth: T,
    )

    companion object {
        /** 2026-12-29(화) 12:00 KST */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private const val ORGANIZER = 90L
        private const val ORGANIZER_ROLE = 2L

        /** 디자인 시안의 메뉴 이름표 9개. */
        private val CONTENTS =
            listOf("온 이유", "요즘 빠진 것", "첫 프로젝트", "파트 오해", "커피 FREE", "최근 본 작업", "협업 꿀팁", "커피 취향", "같이 해볼 것")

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
