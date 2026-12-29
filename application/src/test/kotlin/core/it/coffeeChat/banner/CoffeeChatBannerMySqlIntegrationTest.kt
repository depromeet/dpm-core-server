package core.it.coffeeChat.banner

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.cohort.application.exception.CohortReferencedException
import core.application.cohort.application.service.CohortCommandService
import core.application.cohort.application.service.CohortQueryService
import core.application.cohort.application.service.CohortRoleService
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.image.FakeImageStoragePort
import core.application.member.application.service.MemberActivityService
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
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 실제 MySQL 에서 노출 기간 경계(DATETIME(6) 마이크로초), 정렬·개수 제한, 기수 필터, 수정 시 보존되는 컬럼을 검증한다.
 * 배너 테이블은 엔티티가 아니라 배포용 SQL 파일의 DDL 로 다시 만들어 그 위에서 확인한다.
 * 회원의 기수 소속·역할·활동 상태·권한은 실제 테이블을 읽어 다기수 회원과 관리 권한 재확인 시나리오를 확인한다.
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

    @Autowired lateinit var banners: CoffeeChatBannerPersistencePort

    @Autowired lateinit var commandService: CoffeeChatBannerCommandService

    @Autowired lateinit var queryService: CoffeeChatBannerQueryService

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var cohortQueryService: CohortQueryService

    @Autowired lateinit var storage: FakeImageStoragePort

    private val now = Instant.parse("2026-12-29T04:00:00Z")

    @BeforeEach
    fun fixture() {
        clock.now = now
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
        jdbc.update("insert into roles (role_id, name) values (1, 'DEEPER'), (2, 'ORGANIZER')")
        jdbc.update("insert into permissions (permission_id, resource, action) values (1, 'member', 'update'), (2, 'member', 'read')")
        jdbc.update("insert into role_permissions (role_id, permission_id, granted_at) values (2, 1, now(6)), (2, 2, now(6)), (1, 2, now(6))")
        role(ORGANIZER, roleId = 2, cohortId = 19)
        role(DEEPER, roleId = 1, cohortId = 19)
        role(MULTI_COHORT, roleId = 1, cohortId = 19)
        role(PREVIOUS_ORGANIZER, roleId = 2, cohortId = 18)
        jdbc.update(
            "insert into images (image_id, owner_member_id, object_key, content_type, size_bytes, created_at) values (?, ?, 'images/banner', 'image/png', 10, now(6))",
            IMAGE.value,
            ORGANIZER.value,
        )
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
        assertThat(banners.findVisible(CohortId(19), now, 10).map { it.id!!.value })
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

        val saved = banners.findById(CoffeeChatBannerId(created.bannerId))!!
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

        val saved = banners.findById(CoffeeChatBannerId(created.bannerId))!!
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

        val saved = banners.findById(CoffeeChatBannerId(created.bannerId))!!
        assertThat(saved.startAt).isEqualTo(Instant.parse("2026-12-31T15:00:00.123456Z"))
        assertThat(saved.endAt).isEqualTo(Instant.parse("2027-01-07T15:00:00.999999Z"))
        assertThat(saved.createdAt).isEqualTo(now.plus(999_999, ChronoUnit.MICROS))

        val widest = commandService.create(ORGANIZER, command(startAt = CoffeeChatBanner.MIN_PERIOD_AT, endAt = CoffeeChatBanner.MAX_PERIOD_AT))

        val savedWidest = banners.findById(CoffeeChatBannerId(widest.bannerId))!!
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
        assertThat(stored).startsWith("1 1 1000-01-").contains(" ~ 9999-12-31 ")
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
        assertThat(visibleIds(DEEPER)).containsExactly(later)
        assertThat(visibleIds(MULTI_COHORT)).isEmpty()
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

        jdbc.update("update images set owner_member_id = ? where image_id = ?", PREVIOUS_ORGANIZER.value, IMAGE.value)
        val created = commandService.create(PREVIOUS_ORGANIZER, command(text = "18기 등록"))
        assertThat(created.cohortId).isEqualTo(18L)
        assertThat(queryService.getManagementBanners(PREVIOUS_ORGANIZER).banners.map { it.bannerId }).containsExactly(previous, created.bannerId)
        assertThat(jdbc.queryForObject("select text from coffee_chat_banners where coffee_chat_banner_id = ?", String::class.java, current))
            .isEqualTo("배너")
    }

    @Test
    fun `배너가 있는 기수는 삭제되지 않고 배너가 없어지면 삭제된다`() {
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (20, '20', false, 0, 0)")
        val cohortCommandService =
            CohortCommandService(cohorts, cohortQueryService, mock(CohortRoleService::class.java), mock(MemberActivityService::class.java))
        assertThat(cohorts.hasAnyReference(CohortId(20))).isFalse()
        insertBanner(20, displayOrder = 0)

        assertThat(cohorts.hasAnyReference(CohortId(20))).isTrue()
        assertThatThrownBy { cohortCommandService.delete(CohortId(20)) }.isInstanceOf(CohortReferencedException::class.java)
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(1L)

        jdbc.update("delete from coffee_chat_banners where cohort_id = 20")
        cohortCommandService.delete(CohortId(20))
        assertThat(jdbc.queryForObject("select count(*) from cohorts where cohort_id = 20", Long::class.java)).isEqualTo(0L)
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
    ) = CoffeeChatBannerSaveCommand(IMAGE, text, LINK_URL, startAt, endAt, displayOrder)

    /** 서비스가 막는 다른 기수 배너까지 넣어야 해서 포트로 직접 저장한다. */
    private fun insertBanner(
        cohortId: Long,
        displayOrder: Int,
        startAt: Instant = now.minus(Duration.ofDays(1)),
        endAt: Instant = now.plus(Duration.ofDays(1)),
    ): Long =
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
            ).id!!
            .value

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
        private val IMAGE = ImageId(12L)

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
