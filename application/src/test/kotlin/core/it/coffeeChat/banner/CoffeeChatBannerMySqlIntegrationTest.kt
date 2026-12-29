package core.it.coffeeChat.banner

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.support.MutableClock
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 실제 MySQL 에서 노출 기간 경계(DATETIME(6) 마이크로초), 정렬·개수 제한, 기수 필터, 수정 시 보존되는 컬럼을 검증한다.
 * 회원의 기수 소속은 member_cohorts 를 실제로 읽어 다기수 회원 시나리오를 확인한다.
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

    private val now = Instant.parse("2026-12-29T04:00:00Z")

    @BeforeEach
    fun fixture() {
        clock.now = now
        listOf("coffee_chat_banners", "images", "member_cohorts", "members", "cohorts").forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (17, '17', false, 0, 0)")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (18, '18', false, 0, 0)")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (19, '19', true, 0, 0)")
        member(ORGANIZER, 19)
        member(DEEPER, 19)
        member(MULTI_COHORT, 17, 19)
        member(PREVIOUS_ONLY, 18)
        member(PREVIOUS_ORGANIZER, 18)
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
        assertThat(queryService.getManagementBanners().banners).isEmpty()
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
        assertThat(queryService.getManagementBanners().banners.map { it.bannerId }).containsExactly(ended, created.bannerId)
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
