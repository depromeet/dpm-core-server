package core.it.memberProfile

import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberActivityService
import core.application.member.application.service.MemberDeletionService
import core.application.member.application.service.MemberManagementCommandService
import core.application.member.application.service.MemberPurgeService
import core.application.member.application.service.access.MemberAccessService
import core.application.member.presentation.request.MemberManagementUpdateRequest
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.domain.authorization.port.inbound.RoleQueryUseCase
import core.domain.authorization.vo.RoleType
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.support.DeploymentSqlSchema
import core.persistence.member.repository.MemberActivityRepository
import core.persistence.member.repository.role.MemberRoleRepository
import core.persistence.member.repository.team.MemberTeamRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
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
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * 명함과 회원 생애주기(영구 삭제·운영진 삭제·활동 정지)의 관계를 배포 SQL 로 만든 테이블 위에서 검증한다.
 * - 회원을 지우면 명함·관심사가 외래키 CASCADE 로 함께 지워지고, 다른 회원의 것은 남는다. 삭제가 롤백되면 그대로 남는다.
 * - 삭제·정지와 명함 저장은 회원 행 잠금으로 순서가 정해진다. 어느 쪽이 먼저 잠그는지를 고정해 양쪽 결과를 확인한다.
 *
 * 삭제·정지는 실제 서비스(MemberPurgeService, MemberDeletionService, MemberManagementCommandService)를 호출한다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [BusinessCardMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
@Import(
    MemberActivityRepository::class,
    MemberRoleRepository::class,
    MemberTeamRepository::class,
    MemberActivityService::class,
    MemberManagementCommandService::class,
    MemberDeletionService::class,
    MemberPurgeService::class,
)
class BusinessCardMemberLifecycleMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var commands: BusinessCardCommandService

    @Autowired lateinit var queries: BusinessCardQueryService

    @Autowired lateinit var purge: MemberPurgeService

    @Autowired lateinit var deletion: MemberDeletionService

    @Autowired lateinit var management: MemberManagementCommandService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    // 영구 삭제의 MASTER 확인에만 쓴다. 역할 판정 자체는 이 테스트의 관심사가 아니다.
    @MockitoBean lateinit var memberAccessService: MemberAccessService

    // 관리 수정이 멤버 타입을 바꿀 때만 쓰는 빈. 활동 정지에서는 호출하지 않는다.
    @MockitoBean lateinit var roleQueries: RoleQueryUseCase

    @BeforeEach
    fun fixture() {
        if (!deploymentSchemaReady) {
            // 재생성이 중간에 실패해도 남은 테이블을 치울 수 있게 정리용 연결을 먼저 등록한다.
            cleanupJdbc = jdbc
            DeploymentSqlSchema.recreate(jdbc, SQL_FILE, CARD_TABLES)
            deploymentSchemaReady = true
        }
        TABLES.forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values ($CURRENT, '19', true, 0, 0)")
        jdbc.update("insert into roles (role_id, name) values ($ROLE_DEEPER, 'DEEPER')")
        jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values ($TEAM, 3, $CURRENT, 0, 0)")
        listOf(TARGET to "가람", OTHER to "나래").forEach { (id, name) ->
            jdbc.update(
                "insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, 'SERVER', 'ACTIVE', now(6))",
                id,
                name,
                "card$id@example.com",
            )
            jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, $CURRENT)", id)
            jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, $ROLE_DEEPER, $CURRENT, now(6))", id)
            jdbc.update("insert into member_teams (member_id, team_id) values (?, $TEAM)", id)
            jdbc.update(
                "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, $CURRENT, 'ACTIVE', now(6), now(6))",
                id,
            )
        }
        `when`(memberAccessService.getRoleType(MemberId(ACTOR))).thenReturn(RoleType.Master)
    }

    @Test
    fun `명함 테이블은 배포 SQL 의 외래키 CASCADE 가 걸린 구조다`() {
        val foreignKeys =
            jdbc.query(
                "select table_name, referenced_table_name, delete_rule from information_schema.referential_constraints " +
                    "where constraint_schema = database() and table_name in ('business_cards', 'business_card_interests') order by table_name",
            ) { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getString(3)) }

        assertThat(foreignKeys).containsExactly(
            Triple("business_card_interests", "business_cards", "CASCADE"),
            Triple("business_cards", "members", "CASCADE"),
        )
    }

    @Test
    fun `MASTER 영구 삭제는 그 회원의 명함과 관심사를 CASCADE 로 지우고 다른 회원의 것은 남긴다`() {
        save(TARGET, "지워질 소개", listOf("백엔드", "커피"))
        save(OTHER, "남는 소개", listOf("브랜딩", "러닝"))

        purge.purge(TARGET, ACTOR)

        assertRemoved(TARGET)
        assertKept(OTHER, "남는 소개", listOf("브랜딩", "러닝"))
    }

    @Test
    fun `운영진 삭제는 그 회원의 명함과 관심사를 CASCADE 로 지우고 다른 회원의 것은 남긴다`() {
        save(TARGET, "지워질 소개", listOf("백엔드", "커피"))
        save(OTHER, "남는 소개", listOf("브랜딩", "러닝"))

        deletion.delete(listOf(TARGET), ACTOR)

        assertRemoved(TARGET)
        assertKept(OTHER, "남는 소개", listOf("브랜딩", "러닝"))
    }

    @Test
    fun `삭제 트랜잭션이 롤백되면 명함과 관심사가 그대로 남는다`() {
        save(TARGET, "남아야 하는 소개", listOf("백엔드", "커피"))

        readCommitted().executeWithoutResult { status ->
            purge.purge(TARGET, ACTOR)
            // 같은 트랜잭션 안에서는 CASCADE 까지 반영돼 보인다.
            assertThat(cardCount(TARGET)).isZero()
            assertThat(count("business_card_interests")).isZero()
            status.setRollbackOnly()
        }

        assertThat(memberExists(TARGET)).isTrue()
        assertKept(TARGET, "남아야 하는 소개", listOf("백엔드", "커피"))
        assertThat(queries.getBusinessCard(MemberId(TARGET), MemberId(TARGET)).interests).containsExactly("백엔드", "커피")
    }

    @Test
    fun `영구 삭제가 먼저 커밋되면 기다리던 저장은 MEMBER-404-04 로 끝나고 고아 행이 없다`() {
        save(TARGET, "삭제 전", listOf("백엔드"))
        save(OTHER, "남는 소개", listOf("브랜딩"))

        val saved = whileHoldingMemberLock({ purge.purge(TARGET, ACTOR) }) { save(TARGET, "삭제 뒤", listOf("늦은 저장")) }

        assertCode(saved, "MEMBER-404-04")
        assertRemoved(TARGET)
        assertKept(OTHER, "남는 소개", listOf("브랜딩"))
    }

    @Test
    fun `운영진 삭제가 먼저 커밋되면 기다리던 최초 저장은 MEMBER-404-04 로 끝나고 행이 생기지 않는다`() {
        val saved = whileHoldingMemberLock({ deletion.delete(listOf(TARGET), ACTOR) }) { save(TARGET, "삭제 뒤", listOf("늦은 저장")) }

        assertCode(saved, "MEMBER-404-04")
        assertRemoved(TARGET)
        assertThat(count("business_cards")).isZero()
    }

    @Test
    fun `저장이 먼저 회원 행을 잠그면 영구 삭제는 기다렸다가 방금 저장된 명함까지 지운다`() {
        save(OTHER, "남는 소개", listOf("브랜딩"))

        val purged =
            whileHoldingMemberLock({
                save(TARGET, "삭제 직전 저장", listOf("백엔드", "커피"))
                assertThat(cardCount(TARGET)).isOne()
            }) { purge.purge(TARGET, ACTOR) }

        assertThat(purged.exceptionOrNull()).isNull()
        assertRemoved(TARGET)
        assertKept(OTHER, "남는 소개", listOf("브랜딩"))
    }

    @Test
    fun `활동 정지가 먼저 커밋되면 기다리던 저장은 MEMBER-404-04 로 끝나고 기존 명함이 바뀌지 않는다`() {
        save(TARGET, "정지 전", listOf("백엔드", "커피"))

        val saved = whileHoldingMemberLock({ suspendActivity(TARGET) }) { save(TARGET, "정지 뒤", listOf("늦은 저장")) }

        assertCode(saved, "MEMBER-404-04")
        assertThat(activityStatus(TARGET)).isEqualTo("SUSPENDED")
        assertKept(TARGET, "정지 전", listOf("백엔드", "커피"))
    }

    @Test
    fun `저장이 먼저 회원 행을 잠그면 활동 정지는 기다렸다가 진행되고 저장한 명함은 남되 조회되지 않는다`() {
        val suspended = whileHoldingMemberLock({ save(TARGET, "정지 직전 저장", listOf("백엔드")) }) { suspendActivity(TARGET) }

        assertThat(suspended.exceptionOrNull()).isNull()
        assertThat(activityStatus(TARGET)).isEqualTo("SUSPENDED")
        assertKept(TARGET, "정지 직전 저장", listOf("백엔드"))
        // 정지된 회원의 명함 행은 남지만 조회 대상 기준에서 빠진다.
        assertCode(runCatching { queries.getBusinessCard(MemberId(TARGET), MemberId(TARGET)) }, "MEMBER-404-04")
        assertCode(runCatching { save(TARGET, "정지 뒤", emptyList()) }, "MEMBER-404-04")
    }

    /**
     * [first] 를 READ_COMMITTED 트랜잭션에서 실행해 회원 행 잠금을 쥔 채로 [second] 를 다른 스레드에서 시작한다.
     * [second] 가 그 잠금을 기다리는 것을 확인한 뒤에 [first] 를 커밋하므로 두 작업의 순서가 고정된다.
     */
    private fun <T> whileHoldingMemberLock(
        first: () -> Unit,
        second: () -> T,
    ): Result<T> {
        val executor = Executors.newSingleThreadExecutor()
        try {
            var waiting: Future<T>? = null
            readCommitted().executeWithoutResult {
                first()
                val holder = requireNotNull(jdbc.queryForObject("select connection_id()", Long::class.java))
                waiting = executor.submit(Callable { second() })
                awaitBlockedBy(holder)
            }
            return runCatching { requireNotNull(waiting).get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    /** 다른 연결이 [holder] 연결의 잠금을 기다릴 때까지 기다린다. 기다리지 않으면 순서가 고정되지 않으므로 실패시킨다. */
    private fun awaitBlockedBy(holder: Long) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val waiters =
                requireNotNull(
                    jdbc.queryForObject(
                        "select count(*) from performance_schema.data_lock_waits w " +
                            "join performance_schema.threads t on t.thread_id = w.blocking_thread_id where t.processlist_id = ?",
                        Long::class.java,
                        holder,
                    ),
                )
            if (waiters > 0) return
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
        }
        error("뒤 작업이 앞 트랜잭션의 회원 행 잠금을 기다리지 않았습니다")
    }

    private fun readCommitted() =
        TransactionTemplate(transactionManager).apply {
            isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
        }

    private fun save(
        memberId: Long,
        introduction: String,
        interests: List<String>,
    ) = commands.saveMyBusinessCard(
        MemberId(memberId),
        BusinessCardSaveRequest(BusinessCardAffiliationType.EMPLOYED, "디프만", introduction, interests),
    )

    private fun suspendActivity(memberId: Long) = management.update(memberId, MemberManagementUpdateRequest(activityStatus = MemberActivityStatus.SUSPENDED))

    /** 회원 행, 명함, 관심사가 모두 없고 부모 없는 행도 남지 않았다. */
    private fun assertRemoved(memberId: Long) {
        assertThat(memberExists(memberId)).isFalse()
        assertThat(cardCount(memberId)).isZero()
        assertThat(
            jdbc.queryForObject(
                "select count(*) from business_card_interests i left join business_cards c on c.business_card_id = i.business_card_id " +
                    "where c.business_card_id is null",
                Int::class.java,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject(
                "select count(*) from business_cards c left join members m on m.member_id = c.member_id where m.member_id is null",
                Int::class.java,
            ),
        ).isZero()
    }

    private fun assertKept(
        memberId: Long,
        introduction: String,
        interests: List<String>,
    ) {
        assertThat(cardCount(memberId)).isOne()
        assertThat(jdbc.queryForObject("select introduction from business_cards where member_id = ?", String::class.java, memberId))
            .isEqualTo(introduction)
        assertThat(
            jdbc.queryForList(
                "select i.name from business_card_interests i join business_cards c on c.business_card_id = i.business_card_id " +
                    "where c.member_id = ? order by i.display_order",
                String::class.java,
                memberId,
            ),
        ).containsExactlyElementsOf(interests)
    }

    private fun assertCode(
        result: Result<*>,
        code: String,
    ) {
        val failure = result.exceptionOrNull()
        val cause = failure?.cause ?: failure
        assertThat(cause).isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).isEqualTo(code) }
    }

    private fun count(table: String): Int = requireNotNull(jdbc.queryForObject("select count(*) from $table", Int::class.java))

    private fun cardCount(memberId: Long): Int = requireNotNull(jdbc.queryForObject("select count(*) from business_cards where member_id = ?", Int::class.java, memberId))

    private fun memberExists(memberId: Long): Boolean = requireNotNull(jdbc.queryForObject("select count(*) from members where member_id = ?", Int::class.java, memberId)) > 0

    private fun activityStatus(memberId: Long): String =
        requireNotNull(
            jdbc.queryForObject(
                "select status from member_cohort_activities where member_id = ? and cohort_id = $CURRENT",
                String::class.java,
                memberId,
            ),
        )

    companion object {
        private const val CURRENT = 19L
        private const val ROLE_DEEPER = 1L
        private const val TEAM = 1903L
        private const val TARGET = 1L
        private const val OTHER = 2L
        private const val ACTOR = 99L
        private const val SQL_FILE = "2612291100_create_business_cards.sql"
        private val CARD_TABLES = listOf("business_card_interests", "business_cards")

        private val TABLES =
            listOf(
                "business_card_interests",
                "business_cards",
                "social_badges",
                "member_activity_events",
                "member_cohort_activities",
                "member_teams",
                "member_roles",
                "member_cohorts",
                "teams",
                "roles",
                "members",
                "cohorts",
            )

        // 배포 SQL 로 다시 만들기 직전에 채워진다. 클래스가 끝나면 이 연결로 테이블을 치운다.
        private var cleanupJdbc: JdbcTemplate? = null
        private var deploymentSchemaReady = false

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /**
         * 외래키가 걸린 테이블을 남겨 두지 않는다. 뒤에 뜨는 다른 통합 테스트 컨텍스트는 Hibernate 가 스키마를 새로 만든다.
         * 재생성이 중간에 실패했어도 자식 → 부모 순서로 지운다.
         */
        @JvmStatic
        @AfterAll
        fun dropDeploymentTables() {
            cleanupJdbc?.let { jdbc -> CARD_TABLES.forEach { jdbc.execute("drop table if exists $it") } }
            cleanupJdbc = null
            deploymentSchemaReady = false
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
