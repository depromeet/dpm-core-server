package core.it.coffeeChat.banner

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.exception.InvalidCoffeeChatBannerException
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.cohort.application.exception.CohortReferencedException
import core.application.cohort.application.service.CohortCommandService
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.image.FakeImageStoragePort
import core.application.support.MutableClock
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.member.MemberActivityFixtures
import core.it.support.DeploymentSqlSchema
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 실제 MySQL 에서 노출 기간 경계(DATETIME(6) 마이크로초), 정렬·개수 제한, 기수 필터, 수정 시 보존되는 컬럼을 검증한다.
 * 배너 테이블은 엔티티가 아니라 배포용 SQL 파일의 DDL 로 다시 만들어 그 위에서 확인한다.
 * 회원의 기수 소속·역할·활동 상태·권한은 실제 테이블을 읽어 다기수 회원과 관리 권한 재확인 시나리오를 확인한다.
 * 배너 등록과 기수 삭제·전환이 겹치는 순서는 실제 트랜잭션과 기수 잠금으로 제어해 확인한다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatBannerMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatBannerMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var probedClock: ProbedClock

    @Autowired lateinit var probedProfileCards: ProbedMemberProfileCards

    @Autowired lateinit var probedRoles: ProbedRoles

    @Autowired lateinit var banners: CoffeeChatBannerPersistencePort

    @Autowired lateinit var commandService: CoffeeChatBannerCommandService

    @Autowired lateinit var queryService: CoffeeChatBannerQueryService

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var cohortCommandService: CohortCommandService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var storage: FakeImageStoragePort

    private val now = Instant.parse("2026-12-29T04:00:00Z")

    @BeforeEach
    fun fixture() {
        clock.now = now
        probedClock.onInstant = null
        probedProfileCards.afterRead = null
        probedRoles.afterPermissionRead = null
        storage.calls.clear()
        // DDL 은 암묵적으로 커밋되므로 트랜잭션 밖인 여기서 실행한다
        DeploymentSqlSchema.recreate(jdbc, "2612291300_coffee_chat_banners.sql", listOf("coffee_chat_banners"))
        MemberActivityFixtures.clear(jdbc)
        listOf("images", "member_roles", "role_permissions", "permissions", "roles", "member_cohorts", "members", "cohorts")
            .forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (17, '17', false, 0, 0)")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (18, '18', false, 0, 0)")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (19, '19', true, 0, 0)")
        member(ORGANIZER, 19)
        member(DEEPER, 19)
        member(MULTI_COHORT, 17, 19)
        member(PREVIOUS_ONLY, 18)
        member(PREVIOUS_ORGANIZER, 18)
        MemberActivityFixtures.seed(jdbc)
        // 기수 소속이 없는 마스터: 참조가 하나도 없는 기수에서도 배너를 관리할 수 있다
        member(MASTER)
        jdbc.update("insert into roles (role_id, name) values (1, 'DEEPER'), (2, 'ORGANIZER'), (3, 'MASTER')")
        jdbc.update("insert into permissions (permission_id, resource, action) values (1, 'member', 'update'), (2, 'member', 'read')")
        jdbc.update(
            "insert into role_permissions (role_id, permission_id, granted_at) values (2, 1, now(6)), (2, 2, now(6)), (1, 2, now(6)), (3, 1, now(6))",
        )
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, 3, null, now(6))", MASTER.value)
        role(ORGANIZER, roleId = 2, cohortId = 19)
        role(DEEPER, roleId = 1, cohortId = 19)
        role(MULTI_COHORT, roleId = 1, cohortId = 19)
        role(PREVIOUS_ORGANIZER, roleId = 2, cohortId = 18)
        image(IMAGE, ORGANIZER)
        image(MASTER_IMAGE, MASTER)
        image(PREVIOUS_ORGANIZER_IMAGE, PREVIOUS_ORGANIZER)
    }

    @Test
    fun `노출 기간 경계 - 시작 직전과 종료 시각에는 보이지 않고 시작 시각과 종료 직전에는 보인다`() {
        val startAt = now.plus(Duration.ofHours(1))
        val endAt = now.plus(Duration.ofHours(2))
        val banner = commandService.create(ORGANIZER, command(startAt = startAt, endAt = endAt))

        // DATETIME(6) 의 최소 단위(1마이크로초)로 경계를 본다
        clock.now = startAt.minus(1, ChronoUnit.MICROS)
        assertThat(visibleIds(DEEPER)).isEmpty()
        clock.now = startAt
        assertThat(visibleIds(DEEPER)).containsExactly(banner.bannerId)
        clock.now = endAt.minus(1, ChronoUnit.MICROS)
        assertThat(visibleIds(DEEPER)).containsExactly(banner.bannerId)
        clock.now = endAt
        assertThat(visibleIds(DEEPER)).isEmpty()
    }

    @Test
    fun `노출 중인 배너가 4개 이상이면 표시 순서와 ID 순으로 3개만 반환하고 다른 기수와 기간 밖 배너는 제외한다`() {
        val orderTwoFirst = insertBanner(19, displayOrder = 2)
        val orderFive = insertBanner(19, displayOrder = 5)
        val orderZero = insertBanner(19, displayOrder = 0)
        val orderTwoLater = insertBanner(19, displayOrder = 2)
        insertBanner(19, displayOrder = 0, startAt = now.minus(Duration.ofDays(2)), endAt = now)
        insertBanner(19, displayOrder = 0, startAt = now.plusSeconds(1), endAt = now.plus(Duration.ofDays(2)))
        insertBanner(18, displayOrder = 0)

        assertThat(visibleIds(DEEPER)).containsExactly(orderZero, orderTwoFirst, orderTwoLater).doesNotContain(orderFive)
        assertThat(banners.findVisible(CohortId(19), now, 10).map { requireNotNull(it.id).value })
            .containsExactly(orderZero, orderTwoFirst, orderTwoLater, orderFive)
    }

    @Test
    fun `배너가 없으면 빈 목록이다`() {
        assertThat(visibleIds(DEEPER)).isEmpty()
        assertThat(queryService.getManagementBanners(ORGANIZER).banners).isEmpty()
    }

    @Test
    fun `다기수 회원은 현재 기수 배너만 받고 이전 기수에만 속한 회원은 아무 배너도 받지 않는다`() {
        insertBanner(17, displayOrder = 0)
        insertBanner(18, displayOrder = 0)
        val current = insertBanner(19, displayOrder = 0)

        assertThat(visibleIds(MULTI_COHORT)).containsExactly(current)
        assertThat(visibleIds(DEEPER)).containsExactly(current)
        assertThat(visibleIds(PREVIOUS_ONLY)).isEmpty()
        assertThat(visibleIds(PREVIOUS_ORGANIZER)).isEmpty()
    }

    @Test
    fun `등록한 값이 그대로 저장되고 관리 목록은 현재 기수의 종료·예정 배너까지 표시 순서대로 준다`() {
        val startAt = Instant.parse("2026-12-31T15:00:00.123456Z")
        val endAt = Instant.parse("2027-01-07T15:00:00Z")
        val created = commandService.create(ORGANIZER, command(text = "신년 이벤트 🎉", startAt = startAt, endAt = endAt, displayOrder = 3))
        val ended = insertBanner(19, displayOrder = 1, startAt = now.minus(Duration.ofDays(3)), endAt = now.minus(Duration.ofDays(2)))
        insertBanner(18, displayOrder = 0)

        val saved = requireNotNull(banners.findById(CoffeeChatBannerId(created.bannerId)))
        assertThat(listOf(saved.cohortId, saved.imageId, saved.text, saved.linkUrl, saved.startAt, saved.endAt, saved.displayOrder))
            .containsExactly(CohortId(19), IMAGE, "신년 이벤트 🎉", LINK_URL, startAt, endAt, 3)
        assertThat(saved.createdAt).isEqualTo(now)
        assertThat(saved.updatedAt).isEqualTo(now)
        // 응답은 KST: 2026-12-31T15:00:00.123456Z = 2027-01-01 00:00:00.123456 KST
        assertThat(created.startAt.toString()).isEqualTo("2027-01-01T00:00:00.123456")
        assertThat(queryService.getManagementBanners(ORGANIZER).banners.map { it.bannerId }).containsExactly(ended, created.bannerId)
    }

    @Test
    fun `수정하면 값과 수정 시각만 바뀌고 기수와 등록 시각은 유지된다`() {
        val created = commandService.create(ORGANIZER, command(text = "이전", displayOrder = 3))
        clock.now = now.plus(Duration.ofHours(5))
        val endAt = now.plus(Duration.ofHours(6))

        val updated = commandService.update(ORGANIZER, CoffeeChatBannerId(created.bannerId), command(text = "이후", startAt = now, endAt = endAt, displayOrder = 1))

        val saved = requireNotNull(banners.findById(CoffeeChatBannerId(created.bannerId)))
        assertThat(listOf(saved.text, saved.startAt, saved.endAt, saved.displayOrder)).containsExactly("이후", now, endAt, 1)
        assertThat(saved.cohortId).isEqualTo(CohortId(19))
        assertThat(saved.createdAt).isEqualTo(now)
        assertThat(saved.updatedAt).isEqualTo(now.plus(Duration.ofHours(5)))
        assertThat(updated.bannerId).isEqualTo(created.bannerId)
        assertThat(jdbc.queryForObject("select count(*) from coffee_chat_banners", Long::class.java)).isEqualTo(1L)
    }

    @Test
    fun `다른 기수의 배너는 수정할 수 없고 값이 바뀌지 않는다`() {
        val previous = insertBanner(18, displayOrder = 0)

        assertThatThrownBy { commandService.update(ORGANIZER, CoffeeChatBannerId(previous), command(text = "변경")) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)

        assertThat(jdbc.queryForObject("select text from coffee_chat_banners where coffee_chat_banner_id = ?", String::class.java, previous))
            .isEqualTo("배너")
    }

    @Test
    fun `배포용 SQL 로 만든 테이블에는 정의한 컬럼과 인덱스가 있다`() {
        val columns =
            jdbc.queryForList(
                "select column_name from information_schema.columns where table_schema = database() and table_name = 'coffee_chat_banners' order by ordinal_position",
                String::class.java,
            )
        val indexes =
            jdbc.queryForList(
                "select concat(index_name, ':', group_concat(column_name order by seq_in_index)) from information_schema.statistics " +
                    "where table_schema = database() and table_name = 'coffee_chat_banners' group by index_name order by index_name",
                String::class.java,
            )

        assertThat(columns).containsExactly(
            "coffee_chat_banner_id", "cohort_id", "image_id", "text", "link_url", "start_at", "end_at", "display_order", "created_at", "updated_at",
        )
        assertThat(indexes).containsExactlyInAnyOrder("PRIMARY:coffee_chat_banner_id", "idx_coffee_chat_banners_cohort_order:cohort_id,display_order")
    }

    @Test
    fun `조회 시각은 마이크로초로 맞춰 비교해 경계에서 반올림되지 않는다`() {
        val startAt = now.plus(Duration.ofHours(1))
        val endAt = now.plus(Duration.ofHours(2))
        val banner = commandService.create(ORGANIZER, command(startAt = startAt, endAt = endAt))

        // 시작 1나노초 전은 시작 전, 종료 1나노초 전은 아직 노출 중이다
        clock.now = startAt.minusNanos(1)
        assertThat(visibleIds(DEEPER)).isEmpty()
        clock.now = startAt.plusNanos(999)
        assertThat(visibleIds(DEEPER)).containsExactly(banner.bannerId)
        clock.now = endAt.minusNanos(1)
        assertThat(visibleIds(DEEPER)).containsExactly(banner.bannerId)
        clock.now = endAt.plusNanos(1)
        assertThat(visibleIds(DEEPER)).isEmpty()
    }

    @Test
    fun `마이크로초보다 작은 단위는 버리고 저장하며 저장할 수 있는 범위의 끝 시각도 그대로 저장한다`() {
        val startAt = Instant.parse("2026-12-31T15:00:00.123456789Z")
        val endAt = Instant.parse("2027-01-07T15:00:00.999999999Z")
        clock.now = now.plusNanos(999_999_999)
        val created = commandService.create(ORGANIZER, command(startAt = startAt, endAt = endAt))

        val saved = requireNotNull(banners.findById(CoffeeChatBannerId(created.bannerId)))
        assertThat(saved.startAt).isEqualTo(Instant.parse("2026-12-31T15:00:00.123456Z"))
        assertThat(saved.endAt).isEqualTo(Instant.parse("2027-01-07T15:00:00.999999Z"))
        assertThat(saved.createdAt).isEqualTo(now.plus(999_999, ChronoUnit.MICROS))

        val widest = commandService.create(ORGANIZER, command(startAt = CoffeeChatBanner.MIN_PERIOD_AT, endAt = CoffeeChatBanner.MAX_PERIOD_AT))

        val savedWidest = requireNotNull(banners.findById(CoffeeChatBannerId(widest.bannerId)))
        assertThat(savedWidest.startAt).isEqualTo(CoffeeChatBanner.MIN_PERIOD_AT)
        assertThat(savedWidest.endAt).isEqualTo(CoffeeChatBanner.MAX_PERIOD_AT)
        // 저장된 값 자체가 DATETIME 이 보장하는 범위 안에 있다
        val stored =
            jdbc.queryForObject(
                "select concat(start_at >= '1000-01-01 00:00:00', ' ', end_at <= '9999-12-31 23:59:59', ' ', start_at, ' ~ ', end_at) " +
                    "from coffee_chat_banners where coffee_chat_banner_id = ?",
                String::class.java,
                widest.bannerId,
            )
        assertThat(stored).startsWith("1 1 1900-01-01 ").contains(" ~ 9999-12-31 ")

        // 하한보다 이른 시각은 저장을 시도하지 않고 기간 오류로 거절한다(율리우스력에만 있는 날짜로 바뀌는 1500-03-10 포함)
        listOf(CoffeeChatBanner.MIN_PERIOD_AT.minus(1, ChronoUnit.MICROS), Instant.parse("1500-03-10T00:00:00Z")).forEach { tooEarly ->
            assertThatThrownBy { commandService.create(ORGANIZER, command(startAt = tooEarly)) }
                .isInstanceOf(InvalidCoffeeChatBannerException::class.java)
        }
        assertThat(jdbc.queryForObject("select count(*) from coffee_chat_banners", Long::class.java)).isEqualTo(2L)
        clock.now = now
        assertThat(visibleIds(DEEPER)).contains(widest.bannerId)
    }

    @Test
    fun `표시 순서는 음수와 정수 범위의 끝 값도 저장하고 그 순서대로 노출한다`() {
        val max = commandService.create(ORGANIZER, command(displayOrder = Int.MAX_VALUE)).bannerId
        val zero = commandService.create(ORGANIZER, command(displayOrder = 0)).bannerId
        val min = commandService.create(ORGANIZER, command(displayOrder = Int.MIN_VALUE)).bannerId
        val minusOne = commandService.create(ORGANIZER, command(displayOrder = -1)).bannerId

        assertThat(visibleIds(DEEPER)).containsExactly(min, minusOne, zero)
        assertThat(queryService.getManagementBanners(ORGANIZER).banners.map { it.bannerId }).containsExactly(min, minusOne, zero, max)
    }

    @Test
    fun `DB 에 직접 들어간 https 가 아닌 링크의 배너는 노출하지 않고 다음 순서의 배너로 채운다`() {
        val first = insertBanner(19, displayOrder = 0)
        insertRawBanner(19, displayOrder = 1, linkUrl = "http://example.com/events")
        insertRawBanner(19, displayOrder = 2, linkUrl = "dpmcore://coffee-chat")
        val second = insertBanner(19, displayOrder = 3)
        insertRawBanner(19, displayOrder = 4, linkUrl = "example.com/no-scheme")
        val third = insertBanner(19, displayOrder = 5)
        val fourth = insertBanner(19, displayOrder = 6)

        assertThat(visibleIds(DEEPER)).containsExactly(first, second, third).doesNotContain(fourth)
        // 내려준 배너의 읽기 URL 만 만든다
        assertThat(storage.calls).hasSize(3)
        // 관리 목록에는 그대로 보여 운영진이 고칠 수 있다
        assertThat(queryService.getManagementBanners(ORGANIZER).banners).hasSize(7)
    }

    @Test
    fun `활성 기수보다 나중에 만든 기수 소속이 있어도 활성 기수 소속이면 배너를 받는다`() {
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (20, '20', false, 0, 0)")
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, 20)", DEEPER.value)
        val current = insertBanner(19, displayOrder = 0)
        val later = insertBanner(20, displayOrder = 0)

        assertThat(visibleIds(DEEPER)).containsExactly(current)

        activate(20)
        // 소속만으로는 받지 못한다. 20기의 역할과 활동 상태까지 있어야 한다.
        assertThat(visibleIds(DEEPER)).isEmpty()
        role(DEEPER, roleId = 1, cohortId = 20)
        jdbc.update(
            "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, 20, 'ACTIVE', now(6), now(6))",
            DEEPER.value,
        )
        assertThat(visibleIds(DEEPER)).containsExactly(later)
        assertThat(visibleIds(MULTI_COHORT)).isEmpty()
    }

    @Test
    fun `활동이 정지되거나 종료됐거나 역할이 없는 현재 기수 회원은 배너와 이미지 읽기 URL 을 받지 못한다`() {
        insertBanner(19, displayOrder = 0)

        listOf("SUSPENDED", "ENDED").forEach { status ->
            jdbc.update("update member_cohort_activities set status = ? where member_id = ? and cohort_id = 19", status, DEEPER.value)
            assertThat(visibleIds(DEEPER)).describedAs(status).isEmpty()
        }
        jdbc.update("delete from member_roles where member_id = ?", MULTI_COHORT.value)
        assertThat(visibleIds(MULTI_COHORT)).describedAs("역할 없음").isEmpty()
        assertThat(storage.calls).isEmpty()

        assertThat(visibleIds(ORGANIZER)).hasSize(1)
        assertThat(storage.calls).hasSize(1)
    }

    @Test
    fun `자격을 확인한 직후 활동 정지와 새 배너 등록이 커밋돼도 정지된 회원에게 새 배너와 이미지 읽기 URL 을 주지 않는다`() {
        val existing = insertBanner(19, displayOrder = 1)
        var later = 0L

        val visible =
            visibleIdsWithCommitAfterEligibilityCheck {
                jdbc.update("update member_cohort_activities set status = 'SUSPENDED' where member_id = ? and cohort_id = 19", DEEPER.value)
                later = insertBanner(19, displayOrder = 0)
            }

        // 자격을 확인한 시점의 배너만 준다. 정지 뒤에 등록된 배너는 이 회원이 활동 회원이던 시점에 없던 배너다.
        assertThat(visible).containsExactly(existing).doesNotContain(later)
        assertThat(storage.calls).hasSize(1)

        // 정지가 커밋된 뒤에 시작한 조회는 아무것도 받지 못하고 읽기 URL 도 더 만들지 않는다
        assertThat(visibleIds(DEEPER)).isEmpty()
        assertThat(storage.calls).hasSize(1)
        assertThat(visibleIds(ORGANIZER)).containsExactly(later, existing)
    }

    @Test
    fun `자격을 확인한 직후 활성 기수가 바뀌고 이전 기수 배너가 등록돼도 그 배너를 주지 않는다`() {
        val existing = insertBanner(19, displayOrder = 1)
        var later = 0L

        val visible =
            visibleIdsWithCommitAfterEligibilityCheck {
                activate(18)
                later = insertBanner(19, displayOrder = 0)
            }

        assertThat(visible).containsExactly(existing).doesNotContain(later)
        assertThat(storage.calls).hasSize(1)
        assertThat(visibleIds(DEEPER)).isEmpty()
    }

    @Test
    fun `배너 조회의 자격 확인은 읽기 전용 REPEATABLE READ 트랜잭션 안이고 이미지 읽기 URL 은 트랜잭션 밖에서 만든다`() {
        insertBanner(19, displayOrder = 0)
        val readOnlyAtEligibilityCheck = mutableListOf<Boolean>()
        probedProfileCards.afterRead = { readOnlyAtEligibilityCheck += TransactionSynchronizationManager.isCurrentTransactionReadOnly() }

        // 시각은 두 번 읽는다. 자격을 확인한 뒤 노출 기간을 판정할 때와, 이미지 읽기 URL 의 만료 시각을 정할 때다.
        val states = connectionStateInService { assertThat(visibleIds(DEEPER)).hasSize(1) }

        assertThat(readOnlyAtEligibilityCheck).containsExactly(true)
        assertThat(states).containsExactly("트랜잭션 안 REPEATABLE-READ", "트랜잭션 밖 REPEATABLE-READ")
        assertThat(storage.calls).hasSize(1)
    }

    @Test
    fun `현재 활성 기수의 운영진이 아니면 등록·수정·관리 조회가 거절되고 아무것도 바뀌지 않는다`() {
        val existing = insertBanner(19, displayOrder = 0)

        listOf(DEEPER, PREVIOUS_ORGANIZER, PREVIOUS_ONLY, MemberId(999L)).forEach { memberId ->
            assertAccessDenied { commandService.create(memberId, command(text = "등록")) }
            assertAccessDenied { commandService.update(memberId, CoffeeChatBannerId(existing), command(text = "변경")) }
            assertAccessDenied { queryService.getManagementBanners(memberId) }
        }
        assertThat(jdbc.queryForList("select text from coffee_chat_banners", String::class.java)).containsExactly("배너")
    }

    @Test
    fun `활성 기수가 바뀌면 이전 기수 운영진은 거절되고 새 활성 기수 운영진만 그 기수 배너를 관리한다`() {
        val previous = insertBanner(18, displayOrder = 0)
        val current = insertBanner(19, displayOrder = 0)

        // 권한 계산 뒤 활성 기수가 18기로 바뀐 상황. 18기 운영진의 활동 상태도 전환과 함께 활동 중이 된다.
        activate(18)
        jdbc.update("update member_cohort_activities set status = 'ACTIVE' where member_id = ? and cohort_id = 18", PREVIOUS_ORGANIZER.value)
        jdbc.update("update member_cohort_activities set status = 'ENDED' where cohort_id = 19")

        assertAccessDenied { commandService.create(ORGANIZER, command(text = "등록")) }
        assertAccessDenied { commandService.update(ORGANIZER, CoffeeChatBannerId(previous), command(text = "변경")) }
        assertAccessDenied { commandService.update(ORGANIZER, CoffeeChatBannerId(current), command(text = "변경")) }
        assertAccessDenied { queryService.getManagementBanners(ORGANIZER) }

        val created = commandService.create(PREVIOUS_ORGANIZER, command(text = "18기 등록", imageId = PREVIOUS_ORGANIZER_IMAGE))
        assertThat(created.cohortId).isEqualTo(18L)
        assertThat(queryService.getManagementBanners(PREVIOUS_ORGANIZER).banners.map { it.bannerId }).containsExactly(previous, created.bannerId)
        assertThat(jdbc.queryForObject("select text from coffee_chat_banners where coffee_chat_banner_id = ?", String::class.java, current))
            .isEqualTo("배너")
    }

    @Test
    fun `관리 권한을 확인한 직후 권한 회수와 새 배너 등록이 커밋돼도 권한을 잃은 회원에게 새 배너를 주지 않는다`() {
        val existing = insertBanner(19, displayOrder = 1)
        var later = 0L

        val managed =
            managementIdsWithCommitAfterPermissionCheck {
                jdbc.update("delete from member_roles where member_id = ?", ORGANIZER.value)
                // 아직 노출 전인 배너
                later = insertBanner(19, displayOrder = 0, startAt = now.plusSeconds(3600), endAt = now.plusSeconds(7200))
            }

        assertThat(managed).containsExactly(existing).doesNotContain(later)
        // 회수가 커밋된 뒤의 조회는 거절된다. 권한이 남은 마스터는 새 배너까지 본다.
        assertAccessDenied { queryService.getManagementBanners(ORGANIZER) }
        assertThat(managementIds(MASTER)).containsExactly(later, existing)
    }

    @Test
    fun `관리 권한을 확인한 직후 활성 기수가 바뀌고 이전 기수 배너가 등록돼도 그 배너를 주지 않는다`() {
        val existing = insertBanner(19, displayOrder = 1)
        var later = 0L

        val managed =
            managementIdsWithCommitAfterPermissionCheck {
                activate(18)
                later = insertBanner(19, displayOrder = 0)
            }

        assertThat(managed).containsExactly(existing).doesNotContain(later)
        assertAccessDenied { queryService.getManagementBanners(ORGANIZER) }
    }

    @Test
    fun `관리 목록은 프록시를 거쳐 읽기 전용 REPEATABLE READ 트랜잭션 하나에서 읽는다`() {
        val existing = insertBanner(19, displayOrder = 0)
        val observed = mutableListOf<String>()
        probedRoles.afterPermissionRead = {
            val readOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            observed += "${TransactionSynchronizationManager.isActualTransactionActive()} $readOnly ${isolationLevel()}"
        }

        assertThat(AopUtils.isAopProxy(queryService)).isTrue()
        assertThat(managementIds(ORGANIZER)).containsExactly(existing)

        assertThat(observed).containsExactly("true true REPEATABLE-READ")
        assertThat(storage.calls).isEmpty()
    }

    @Test
    fun `배너가 있는 기수는 삭제되지 않고 배너가 없어지면 삭제된다`() {
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (20, '20', false, 0, 0)")
        assertThat(cohorts.hasAnyReference(CohortId(20))).isFalse()
        insertBanner(20, displayOrder = 0)

        assertThat(cohorts.hasAnyReference(CohortId(20))).isTrue()
        assertThatThrownBy { cohortCommandService.delete(CohortId(20)) }.isInstanceOf(CohortReferencedException::class.java)
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(1L)

        jdbc.update("delete from coffee_chat_banners where cohort_id = 20")
        cohortCommandService.delete(CohortId(20))
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(0L)
    }

    @Test
    fun `배너 등록이 먼저 기수를 잠그면 기수 삭제는 기다렸다가 참조가 있어 거절된다`() {
        emptyActiveCohort(20)

        val deletion =
            holdThenRelease(
                holder = { commandService.create(MASTER, command(text = "20기 등록", imageId = MASTER_IMAGE)) },
                waiters = listOf { cohortCommandService.delete(CohortId(20)) },
            ).single()

        assertThat(deletion.exceptionOrNull()).isInstanceOf(CohortReferencedException::class.java)
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(1L)
        assertThat(jdbc.queryForList("select cohort_id from coffee_chat_banners", Long::class.java)).containsExactly(20L)
    }

    @Test
    fun `기수 삭제가 먼저 커밋되면 기다리던 배너 등록은 실패하고 배너 행이 남지 않는다`() {
        emptyActiveCohort(20)

        val creation =
            holdThenRelease(
                holder = { cohortCommandService.delete(CohortId(20)) },
                waiters = listOf { commandService.create(MASTER, command(text = "20기 등록", imageId = MASTER_IMAGE)) },
            ).single()

        // 삭제된 기수가 유일한 활성 기수였으므로 등록할 기수가 없다
        assertThat(creation.exceptionOrNull()).isInstanceOf(CohortNotFoundException::class.java)
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(0L)
        assertThat(jdbc.queryForObject("select count(*) from coffee_chat_banners", Long::class.java)).isEqualTo(0L)
    }

    @Test
    fun `기수 전환이 먼저 커밋되면 기다리던 배너 등록은 새 활성 기수 기준으로 권한을 판단한다`() {
        // 전환 전(19기 활성)에는 19기 운영진만 등록할 수 있다. 18기 운영진의 활동 상태는 전환 뒤에도 유효하게 둔다.
        jdbc.update("update member_cohort_activities set status = 'ACTIVE' where member_id = ? and cohort_id = 18", PREVIOUS_ORGANIZER.value)
        assertAccessDenied { commandService.create(PREVIOUS_ORGANIZER, command(text = "전환 전", imageId = PREVIOUS_ORGANIZER_IMAGE)) }

        val (formerOrganizer, newOrganizer) =
            holdThenRelease(
                holder = { cohortCommandService.activateCohort(CohortId(18)) },
                waiters =
                    listOf(
                        { commandService.create(ORGANIZER, command(text = "19기 운영진 등록")) },
                        { commandService.create(PREVIOUS_ORGANIZER, command(text = "18기 운영진 등록", imageId = PREVIOUS_ORGANIZER_IMAGE)) },
                    ),
            )

        // 요청 시점에는 19기 운영진이었어도, 잠금을 얻은 뒤의 활성 기수(18기)에서는 운영진이 아니다
        assertThat(formerOrganizer.exceptionOrNull())
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(GlobalExceptionCode.ACCESS_DENIED) }
        assertThat(newOrganizer.getOrThrow().cohortId).isEqualTo(18L)
        assertThat(jdbc.queryForList("select concat(cohort_id, ':', text) from coffee_chat_banners", String::class.java))
            .containsExactly("18:18기 운영진 등록")
    }

    @Test
    fun `기수 전환이 먼저 커밋되면 기다리던 배너 수정은 새 활성 기수 기준으로 거절되고 배너는 바뀌지 않는다`() {
        val banner = CoffeeChatBannerId(insertBanner(19, displayOrder = 0))
        jdbc.update("update member_cohort_activities set status = 'ACTIVE' where member_id = ? and cohort_id = 18", PREVIOUS_ORGANIZER.value)
        val before = bannerRow(banner)

        // 전환 전(19기 활성)이라면 19기 운영진의 수정은 받아들여졌을 요청이다
        val (formerOrganizer, newOrganizer) =
            holdThenRelease(
                holder = { cohortCommandService.activateCohort(CohortId(18)) },
                waiters =
                    listOf(
                        { commandService.update(ORGANIZER, banner, command(text = "19기 운영진 변경")) },
                        {
                            commandService.update(
                                PREVIOUS_ORGANIZER,
                                banner,
                                command(text = "18기 운영진 변경", imageId = PREVIOUS_ORGANIZER_IMAGE),
                            )
                        },
                    ),
            )

        // 잠금을 얻은 뒤의 활성 기수(18기)에서는 운영진이 아니므로 403 이다
        assertThat(formerOrganizer.exceptionOrNull()).isInstanceOfSatisfying(BusinessException::class.java) {
            assertThat(it.getCode()).isEqualTo(GlobalExceptionCode.ACCESS_DENIED)
            assertThat(it.getCode().getCode()).isEqualTo("GLOBAL-403-01")
        }
        // 새 활성 기수의 운영진에게 19기 배너는 없는 배너다: 404
        assertThat(newOrganizer.exceptionOrNull()).isInstanceOfSatisfying(CoffeeChatBannerNotFoundException::class.java) {
            assertThat(it.getCode().getCode()).isEqualTo("COFFEE_CHAT_BANNER-404-01")
        }
        assertThat(bannerRow(banner)).isEqualTo(before)
    }

    @Test
    fun `배너 등록과 수정은 READ_COMMITTED 트랜잭션 안에서 실행된다`() {
        val existing = CoffeeChatBannerId(insertBanner(19, displayOrder = 0))
        // 연결의 기본 격리 수준은 REPEATABLE READ 다. 서비스가 수준을 지정하지 않으면 트랜잭션 안에서도 이 값이 보인다.
        assertThat(isolationLevel()).isEqualTo("REPEATABLE-READ")

        val onCreate = connectionStateInService { commandService.create(ORGANIZER, command(text = "등록")) }
        val onUpdate = connectionStateInService { commandService.update(ORGANIZER, existing, command(text = "변경")) }

        assertThat(onCreate).isNotEmpty().containsOnly("트랜잭션 안 READ-COMMITTED")
        assertThat(onUpdate).isNotEmpty().containsOnly("트랜잭션 안 READ-COMMITTED")
        // 트랜잭션이 끝난 연결은 기본 수준으로 돌아간다
        assertThat(isolationLevel()).isEqualTo("REPEATABLE-READ")
    }

    /** 회원 자격을 확인한 직후 [commit] 을 다른 연결의 트랜잭션에서 커밋하고, 그 조회가 돌려준 배너를 본다. */
    private fun visibleIdsWithCommitAfterEligibilityCheck(commit: () -> Unit): List<Long> {
        val otherTransaction =
            TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
        var committed = 0
        probedProfileCards.afterRead = {
            // 아래 커밋 뒤의 확인 조회가 다시 끼어들지 않게 한 번만 실행한다
            probedProfileCards.afterRead = null
            otherTransaction.executeWithoutResult { commit() }
            committed++
        }
        return visibleIds(DEEPER).also { assertThat(committed).isEqualTo(1) }
    }

    /** 관리 권한을 확인한 직후 [commit] 을 다른 연결의 트랜잭션에서 커밋하고, 그 조회가 돌려준 관리 목록을 본다. */
    private fun managementIdsWithCommitAfterPermissionCheck(commit: () -> Unit): List<Long> {
        val otherTransaction =
            TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }
        var committed = 0
        probedRoles.afterPermissionRead = {
            probedRoles.afterPermissionRead = null
            otherTransaction.executeWithoutResult { commit() }
            committed++
        }
        return managementIds(ORGANIZER).also { assertThat(committed).isEqualTo(1) }
    }

    private fun managementIds(memberId: MemberId): List<Long> = queryService.getManagementBanners(memberId).banners.map { it.bannerId }

    /** [action] 을 실행하는 동안 서비스가 시각을 읽는 시점마다, 그 스레드의 트랜잭션 여부와 연결의 격리 수준을 모은다. */
    private fun connectionStateInService(action: () -> Unit): List<String> {
        val observed = mutableListOf<String>()
        probedClock.onInstant = {
            val transaction = if (TransactionSynchronizationManager.isActualTransactionActive()) "트랜잭션 안" else "트랜잭션 밖"
            observed += "$transaction ${isolationLevel()}"
        }
        try {
            action()
        } finally {
            probedClock.onInstant = null
        }
        return observed
    }

    /** 지금 스레드가 쓰는 연결의 격리 수준. 트랜잭션 안에서는 그 트랜잭션의 연결에서 읽는다. */
    private fun isolationLevel(): String = requireNotNull(jdbc.queryForObject("select @@transaction_isolation", String::class.java))

    private fun bannerRow(bannerId: CoffeeChatBannerId): Map<String, Any?> = jdbc.queryForMap("select * from coffee_chat_banners where coffee_chat_banner_id = ?", bannerId.value)

    /**
     * [holder] 를 트랜잭션 안에서 실행해 기수 잠금을 잡은 채로 두고, [waiters] 가 모두 그 잠금을 기다리는 것을 확인한 뒤
     * holder 를 커밋한다. waiters 의 결과를 준 순서대로 돌려준다. holder 가 잠금을 잡기 전에 실패하면 그 예외로 바로 실패한다.
     */
    private fun <T> holdThenRelease(
        holder: () -> Unit,
        waiters: List<() -> T>,
    ): List<Result<T>> {
        // holder 가 잠금을 잡은 연결의 ID. 잡기 전에 실패하면 그 예외가 담긴다.
        val holderConnectionId = CompletableFuture<Long>()
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(waiters.size + 1)
        val transaction =
            TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }
        try {
            val holding =
                pool.submit(
                    Callable {
                        try {
                            transaction.executeWithoutResult {
                                holder()
                                holderConnectionId.complete(requireNotNull(jdbc.queryForObject("select connection_id()", Long::class.java)))
                                check(release.await(20, TimeUnit.SECONDS)) { "잠금을 풀라는 신호를 받지 못했습니다" }
                            }
                        } catch (e: Throwable) {
                            // 이미 연결 ID 를 넘긴 뒤라면 아무 효과가 없고, 이 예외는 아래 holding.get 에서 드러난다
                            holderConnectionId.completeExceptionally(e)
                            throw e
                        }
                    },
                )
            // 연결 ID 를 받은 경우에만 waiters 를 시작한다
            val connectionId =
                try {
                    holderConnectionId.get(20, TimeUnit.SECONDS)
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            val waiting = waiters.map { waiter -> pool.submit(Callable { runCatching { waiter() } }) }
            awaitLockWaiters(connectionId, waiters.size)
            // 잠금이 풀리기 전에는 어느 쪽도 끝나지 않는다
            assertThat(waiting.none { it.isDone }).isTrue()
            release.countDown()
            holding.get(20, TimeUnit.SECONDS)
            return waiting.map { it.get(20, TimeUnit.SECONDS) }
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    /** [blockingConnectionId] 연결이 잡은 잠금을 [count] 개의 다른 트랜잭션이 기다릴 때까지 기다린다. */
    private fun awaitLockWaiters(
        blockingConnectionId: Long,
        count: Int,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val waiting =
                requireNotNull(
                    jdbc.queryForObject(
                        "select count(distinct w.requesting_thread_id) from performance_schema.data_lock_waits w " +
                            "join performance_schema.threads t on t.thread_id = w.blocking_thread_id where t.processlist_id = ?",
                        Long::class.java,
                        blockingConnectionId,
                    ),
                )
            if (waiting >= count) return
            CountDownLatch(1).await(20, TimeUnit.MILLISECONDS)
        }
        error("기수 잠금을 기다리는 트랜잭션이 ${count}개가 되지 않았습니다")
    }

    /** 회원·역할·배너 등 어떤 참조도 없는 [cohortId] 기수를 만들어 유일한 활성 기수로 둔다. */
    private fun emptyActiveCohort(cohortId: Long) {
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (?, ?, false, 0, 0)", cohortId, cohortId.toString())
        activate(cohortId)
        assertThat(cohorts.hasAnyReference(CohortId(cohortId))).isFalse()
    }

    private fun image(
        imageId: ImageId,
        owner: MemberId,
    ) {
        jdbc.update(
            "insert into images (image_id, owner_member_id, object_key, content_type, size_bytes, created_at) values (?, ?, ?, 'image/png', 10, now(6))",
            imageId.value,
            owner.value,
            "images/banner-${imageId.value}",
        )
    }

    private fun assertAccessDenied(block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(GlobalExceptionCode.ACCESS_DENIED) }
    }

    private fun activate(cohortId: Long) {
        jdbc.update("update cohorts set is_active = (cohort_id = ?)", cohortId)
    }

    /** 서비스와 도메인 검증을 거치지 않은 행. 수동 SQL 로 들어간 데이터를 흉내 낸다. */
    private fun insertRawBanner(
        cohortId: Long,
        displayOrder: Int,
        linkUrl: String,
    ) {
        jdbc.update(
            "insert into coffee_chat_banners (cohort_id, image_id, text, link_url, start_at, end_at, display_order, created_at, updated_at) " +
                "values (?, ?, '직접 입력', ?, ?, ?, ?, now(6), now(6))",
            cohortId,
            IMAGE.value,
            linkUrl,
            Timestamp.from(now.minus(Duration.ofDays(1))),
            Timestamp.from(now.plus(Duration.ofDays(1))),
            displayOrder,
        )
    }

    private fun role(
        memberId: MemberId,
        roleId: Long,
        cohortId: Long,
    ) {
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, ?, now(6))", memberId.value, roleId, cohortId)
    }

    private fun visibleIds(memberId: MemberId): List<Long> = queryService.getVisibleBanners(memberId).map { it.id.value }

    private fun command(
        text: String = "배너",
        startAt: Instant = now.minus(Duration.ofDays(1)),
        endAt: Instant = now.plus(Duration.ofDays(1)),
        displayOrder: Int = 0,
        imageId: ImageId = IMAGE,
    ) = CoffeeChatBannerSaveCommand(imageId, text, LINK_URL, startAt, endAt, displayOrder)

    /** 서비스가 막는 다른 기수 배너까지 넣어야 해서 포트로 직접 저장한다. */
    private fun insertBanner(
        cohortId: Long,
        displayOrder: Int,
        startAt: Instant = now.minus(Duration.ofDays(1)),
        endAt: Instant = now.plus(Duration.ofDays(1)),
    ): Long =
        requireNotNull(
            banners
                .save(
                    CoffeeChatBanner.create(
                        cohortId = CohortId(cohortId),
                        imageId = IMAGE,
                        text = "배너",
                        linkUrl = LINK_URL,
                        startAt = startAt,
                        endAt = endAt,
                        displayOrder = displayOrder,
                        now = now,
                    ),
                ).id,
        ).value

    private fun member(
        memberId: MemberId,
        vararg cohortIds: Long,
    ) {
        jdbc.update(
            "insert into members (member_id, name, signup_email, status, created_at) values (?, '회원', ?, 'ACTIVE', ?)",
            memberId.value,
            "member${memberId.value}@example.com",
            Timestamp.from(now),
        )
        cohortIds.forEach { jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId.value, it) }
    }

    companion object {
        private const val LINK_URL = "https://example.com/events/coffee-chat"
        private val ORGANIZER = MemberId(1L)
        private val DEEPER = MemberId(2L)
        private val MULTI_COHORT = MemberId(3L)
        private val PREVIOUS_ONLY = MemberId(4L)
        private val PREVIOUS_ORGANIZER = MemberId(5L)
        private val MASTER = MemberId(6L)
        private val IMAGE = ImageId(12L)
        private val MASTER_IMAGE = ImageId(13L)
        private val PREVIOUS_ORGANIZER_IMAGE = ImageId(14L)

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
