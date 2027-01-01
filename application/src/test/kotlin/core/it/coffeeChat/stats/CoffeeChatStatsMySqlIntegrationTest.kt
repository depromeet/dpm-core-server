package core.it.coffeeChat.stats

import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.stats.application.service.CoffeeChatStatsQueryService
import core.application.coffeeChat.stats.presentation.response.CoffeeChatStatsResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberCommandService
import core.application.member.application.service.MemberQueryService
import core.application.member.application.service.cohort.MemberCohortService
import core.application.member.application.service.oauth.MemberOAuthService
import core.application.member.application.service.role.MemberRoleService
import core.application.member.application.service.team.MemberTeamService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.support.CoffeeChatReviewTestFixture.Companion.met
import core.application.support.CoffeeChatReviewTestFixture.Companion.noShow
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.coffeeChat.stats.port.outbound.CoffeeChatStatsPersistencePort
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule
import core.domain.coffeeChat.stats.vo.CoffeeChatReviewKeywordCount
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.port.outbound.MemberOAuthPersistencePort
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.port.outbound.MemberTeamPersistencePort
import core.domain.member.vo.MemberId
import core.domain.membercredential.port.outbound.MemberCredentialPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.review.CoffeeChatReviewMySqlFixture
import core.persistence.coffeeChat.stats.repository.CoffeeChatStatsRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.aop.framework.ProxyFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.springframework.transaction.interceptor.TransactionInterceptor
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 명함의 커피챗 지표(응답 통계, 받은 후기 키워드 집계)를 실제 MySQL 에서 검증한다.
 * 명함·커피챗 설정·신청·회차·후기·후기 키워드 테이블은 배포 SQL(db/pending)의 DDL 로 다시 만든 것이다.
 *
 * Fake 로는 볼 수 없는 것
 * - 집계 SQL 이 방향(받은 신청만, 상대가 쓴 후기만)을 실제로 가리는지, 다른 회원의 행이 섞이지 않는지
 * - 응답 기한과 작성 기한의 경계가 DATETIME(6) 비교에서 마이크로초 단위로 맞는지
 * - 응답 서비스(수락·거절·철회)와 후기 작성 서비스가 실제로 남긴 행이 집계에 어떻게 잡히는지
 * - 한 번의 조회가 데이터 양과 무관하게 같은 수의 SQL 만 쓰는지, 그 SQL 이 기존 인덱스로 도는지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatStatsMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatStatsMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatStatsQueryService

    @Autowired lateinit var statsPort: CoffeeChatStatsPersistencePort

    @Autowired lateinit var businessCards: BusinessCardQueryService

    @Autowired lateinit var responseService: CoffeeChatRequestResponseService

    @Autowired lateinit var reviewService: CoffeeChatReviewCommandService

    @Autowired lateinit var members: MemberPersistencePort

    @Autowired lateinit var memberTeams: MemberTeamPersistencePort

    @Autowired lateinit var memberCohorts: MemberCohortPersistencePort

    @Autowired lateinit var memberRoles: MemberRolePersistencePort

    @Autowired lateinit var memberOAuths: MemberOAuthPersistencePort

    @Autowired lateinit var memberCredentials: MemberCredentialPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var dsl: DSLContext

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatReviewMySqlFixture

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatReviewMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..6L).forEach { fixture.deeper(it) }
    }

    // ---------- 값이 없을 때 ----------

    @Test
    fun `받은 신청과 받은 후기가 없으면 신청 건수는 0 이고 비율·평균·요약과 후기 건수는 null, 키워드는 빈 리스트다`() {
        // 다른 회원끼리의 신청과 후기만 있다.
        request(2, 3, "REJECTED", respondedAfter = Duration.ofHours(1))
        fixture.review(fixture.appointment(2, 3), writerId = 2, comment = "좋았어요")

        val stats = get(ME)

        assertThat(stats.response.settledRequestCount).isZero()
        assertThat(stats.response.respondedInTimeCount).isZero()
        assertThat(stats.response.responseRate).isNull()
        assertThat(stats.response.averageResponseSeconds).isNull()
        assertReviewsHidden(stats)
        assertThat(stats.summary).isNull()
    }

    // ---------- 응답 통계 ----------

    @Test
    fun `받은 신청만 세고 수락·거절은 응답, 기한 지난 대기와 만료는 무응답, 기한 남은 대기와 철회는 제외한다`() {
        // 응답 2건: 수락(2시간 뒤), 거절(5시간 30분 뒤)
        request(2, ME, "CONFIRMED", respondedAfter = Duration.ofHours(2))
        request(3, ME, "REJECTED", respondedAfter = Duration.ofMinutes(330))
        // 무응답 2건: 기한이 지났는데 대기로 남은 신청, 만료로 저장된 신청
        request(4, ME, "PENDING")
        request(5, ME, "EXPIRED", respondedAfter = Duration.ofDays(7))
        // 분모에서 빠지는 3건: 기한이 남은 대기, 기한이 지난 뒤에 보는 철회, 기한이 남은 철회
        request(6, ME, "PENDING", requestedAt = NOW.minus(Duration.ofDays(1)))
        request(2, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(40), requestedAt = OLD.minus(Duration.ofDays(30)))
        request(3, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1), requestedAt = NOW.minus(Duration.ofDays(1)))
        // 내가 보낸 신청은 내 통계가 아니라 받은 회원의 통계다.
        request(ME, 2, "REJECTED", respondedAfter = Duration.ofHours(90))
        request(ME, 3, "PENDING")
        // 다른 회원끼리의 신청
        request(4, 5, "CONFIRMED", respondedAfter = Duration.ofHours(70))

        val mine = get(ME).response

        assertThat(mine.settledRequestCount).isEqualTo(4)
        assertThat(mine.respondedInTimeCount).isEqualTo(2)
        assertThat(mine.responseRate).isEqualTo(50)
        // (2시간 + 5시간 30분) ÷ 2 = 3시간 45분. 철회·만료까지 걸린 시간과 다른 회원의 응답 시간은 들어가지 않는다.
        assertThat(mine.averageResponseSeconds).isEqualTo(13_500)

        // 내가 보낸 신청은 받은 회원 쪽에 잡힌다.
        val second = get(2).response
        assertThat(second.settledRequestCount).isEqualTo(1)
        assertThat(second.respondedInTimeCount).isEqualTo(1)
        assertThat(second.responseRate).isEqualTo(100)
        assertThat(second.averageResponseSeconds).isEqualTo(324_000)
        val third = get(3).response
        assertThat(third.settledRequestCount).isEqualTo(1)
        assertThat(third.respondedInTimeCount).isZero()
        assertThat(third.responseRate).isEqualTo(0)
        assertThat(third.averageResponseSeconds).isNull()
    }

    @Test
    fun `대기와 철회만 받았으면 분모가 0 이라 비율과 평균이 null 이다`() {
        request(2, ME, "PENDING", requestedAt = NOW.minus(Duration.ofDays(1)))
        request(3, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1))

        val stats = get(ME).response

        assertThat(stats.settledRequestCount).isZero()
        assertThat(stats.respondedInTimeCount).isZero()
        assertThat(stats.responseRate).isNull()
        assertThat(stats.averageResponseSeconds).isNull()
    }

    @Test
    fun `대기 신청은 응답 기한 정각부터 무응답이고 직전 마이크로초까지는 분모에 없다`() {
        val dueAt = Instant.parse("2027-01-21T04:05:06.123456Z")
        request(2, ME, "PENDING", requestedAt = dueAt.minus(Duration.ofDays(7)), responseDueAt = dueAt)

        clock.now = dueAt.minus(1, ChronoUnit.MICROS)
        assertThat(get(ME).response.settledRequestCount).isZero()
        assertThat(get(ME).response.responseRate).isNull()

        clock.now = dueAt
        val atDue = get(ME).response
        assertThat(atDue.settledRequestCount).isEqualTo(1)
        assertThat(atDue.respondedInTimeCount).isZero()
        assertThat(atDue.responseRate).isEqualTo(0)
        assertThat(atDue.averageResponseSeconds).isNull()

        // 판정 시각의 마이크로초 아래는 버린다. 기한 직전 999 나노초는 아직 기한 전이다.
        clock.now = dueAt.minusNanos(1)
        assertThat(get(ME).response.settledRequestCount).isZero()
    }

    @Test
    fun `평균 응답 시간은 마이크로초까지 더한 뒤 초 단위로 반올림한다`() {
        // 1.4초 + 1.6초 + 1.499999초 = 4.499999초 → 평균 1.499999…초 → 1초
        request(2, ME, "REJECTED", respondedAfter = Duration.ofMillis(1_400))
        request(3, ME, "REJECTED", respondedAfter = Duration.ofMillis(1_600))
        val last = request(4, ME, "CONFIRMED", respondedAfter = Duration.of(1_499_999, ChronoUnit.MICROS))
        assertThat(get(ME).response.averageResponseSeconds).isEqualTo(1)

        // 마지막 건이 1.5초면 합이 4.5초, 평균 1.5초 → 2초
        fixture.requests.changeStatus(last, "CONFIRMED", OLD.plus(Duration.ofMillis(1_500)))
        assertThat(get(ME).response.averageResponseSeconds).isEqualTo(2)
    }

    @Test
    fun `응답 서비스로 수락·거절·철회한 신청이 그대로 통계에 잡힌다`() {
        // 2026-12-29(화) 12:00 KST 에 받은 신청 네 건. 후보 일시는 2027-01-04(월) 19:00, 20:00 KST 다.
        val requestedAt = Instant.parse("2026-12-29T03:00:00Z")
        val accepted = request(2, ME, "PENDING", requestedAt = requestedAt)
        val rejected = request(3, ME, "PENDING", requestedAt = requestedAt)
        val withdrawn = request(4, ME, "PENDING", requestedAt = requestedAt)
        request(5, ME, "PENDING", requestedAt = requestedAt)

        // 응답 전에는 넷 다 기한이 남은 대기라 분모가 0 이다.
        clock.now = requestedAt.plus(Duration.ofMinutes(30))
        assertThat(get(ME).response.settledRequestCount).isZero()
        assertThat(get(ME).response.responseRate).isNull()

        clock.now = requestedAt.plus(Duration.ofHours(3))
        responseService.accept(MemberId(ME), CoffeeChatRequestId(accepted), CoffeeChatRequestAcceptRequest("2027-01-04T19:00:00+09:00"))
        clock.now = requestedAt.plus(Duration.ofHours(9))
        responseService.reject(
            MemberId(ME),
            CoffeeChatRequestId(rejected),
            CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.SCHEDULE_MISMATCH, null),
        )
        clock.now = requestedAt.plus(Duration.ofHours(20))
        responseService.withdraw(MemberId(4), CoffeeChatRequestId(withdrawn))

        // 응답 직후: 수락·거절 2건만 분모에 든다. 철회와 기한이 남은 대기는 빠진다.
        val early = get(ME).response
        assertThat(early.settledRequestCount).isEqualTo(2)
        assertThat(early.respondedInTimeCount).isEqualTo(2)
        assertThat(early.responseRate).isEqualTo(100)
        // (3시간 + 9시간) ÷ 2 = 6시간
        assertThat(early.averageResponseSeconds).isEqualTo(21_600)

        // 기한(신청 7일 뒤)이 지나면 응답하지 않은 한 건이 저장 상태는 대기인 채로 무응답이 된다.
        clock.now = requestedAt.plus(Duration.ofDays(7))
        val late = get(ME).response
        assertThat(fixture.requests.requestCount("receiver_member_id = $ME and status = 'PENDING'")).isEqualTo(1)
        assertThat(late.settledRequestCount).isEqualTo(3)
        assertThat(late.respondedInTimeCount).isEqualTo(2)
        assertThat(late.responseRate).isEqualTo(67)
        assertThat(late.averageResponseSeconds).isEqualTo(21_600)
    }

    // ---------- 받은 후기 ----------

    @Test
    fun `키워드 건수·비율과 후기 수·작성자 수를 한 줄 후기가 있는지와 무관하게 센다`() {
        // 내가 받은 회원이었던 약속과 내가 신청자였던 약속 모두에서 상대가 쓴 후기를 센다.
        fixture.review(fixture.appointment(2, ME), writerId = 2, keywords = listOf("COMFORTABLE", "NEW_PERSPECTIVE"))
        fixture.review(fixture.appointment(3, ME), writerId = 3, keywords = listOf("COMFORTABLE"), comment = "이야기가 유익했어요")
        fixture.review(fixture.appointment(ME, 4), writerId = 4, keywords = listOf("WELL_PREPARED", "COMFORTABLE"), comment = "준비를 잘해 오셨어요")
        fixture.review(fixture.appointment(ME, 5), writerId = 5, keywords = listOf("NEW_PERSPECTIVE"))

        val stats = get(ME)

        assertThat(stats.reviewKeywords.reviewCount).isEqualTo(4)
        assertThat(stats.reviewKeywords.writerCount).isEqualTo(4)
        assertThat(stats.reviewKeywords.keywords.map { Triple(it.keyword, it.count, it.rate) })
            .containsExactly(
                Triple(COMFORTABLE, 3L, 75),
                Triple(NEW_PERSPECTIVE, 2L, 50),
                Triple(WELL_PREPARED, 1L, 25),
                Triple(CLEAR_EXPLANATION, 0L, 0),
                Triple(INDUSTRY_INSIGHT, 0L, 0),
            )
        // 한 줄 후기가 있어도 요약 문장은 만들지 않는다.
        assertThat(stats.summary).isNull()
    }

    @Test
    fun `같은 작성자가 여러 약속에서 쓴 후기는 건수대로 세고 작성자 수는 한 번만 센다`() {
        fixture.review(fixture.appointment(2, ME), writerId = 2, keywords = listOf("COMFORTABLE"), comment = "첫 만남")
        fixture.review(
            fixture.appointment(ME, 2, meetingAt = MEETING_AT.plus(Duration.ofDays(1))),
            writerId = 2,
            keywords = listOf("COMFORTABLE", "INDUSTRY_INSIGHT"),
            comment = "두 번째 만남",
        )
        fixture.review(
            fixture.appointment(2, ME, meetingAt = MEETING_AT.plus(Duration.ofDays(2))),
            writerId = 2,
            keywords = listOf("INDUSTRY_INSIGHT"),
        )
        fixture.review(fixture.appointment(3, ME), writerId = 3, keywords = listOf("INDUSTRY_INSIGHT"))

        val stats = aggregate(ME)

        assertThat(stats.tally.reviewCount).isEqualTo(4)
        assertThat(stats.tally.writerCount).isEqualTo(2)
        assertThat(stats.keywords.map { Triple(it.keyword, it.count, it.ratePercent) }.take(2))
            .containsExactly(Triple(INDUSTRY_INSIGHT, 3L, 75), Triple(COMFORTABLE, 2L, 50))
    }

    @Test
    fun `노쇼 접수는 집계에 들지 않고 있든 없든 응답이 같다`() {
        val received = fixture.appointment(2, ME)
        val sent = fixture.appointment(ME, 3)
        val withoutNoShow = get(ME)
        fixture.review(received, writerId = 2, type = "NO_SHOW")
        fixture.review(sent, writerId = 3, type = "NO_SHOW")

        assertThat(get(ME)).isEqualTo(withoutNoShow)
        assertThat(aggregate(ME).tally.reviewCount).isZero()

        // 만난 후기와 섞여 있어도 만난 후기만 센다.
        fixture.review(fixture.appointment(4, ME), writerId = 4, keywords = listOf("CLEAR_EXPLANATION"), comment = "설명이 좋았어요")
        val stats = aggregate(ME)
        assertThat(stats.tally.reviewCount).isEqualTo(1)
        assertThat(stats.tally.writerCount).isEqualTo(1)
        assertThat(stats.keywords.first().let { it.keyword to it.ratePercent }).isEqualTo(CLEAR_EXPLANATION to 100)
    }

    @Test
    fun `내가 쓴 후기는 내 집계에 들지 않고 상대의 집계에 든다`() {
        val appointment = fixture.appointment(ME, 2)
        fixture.review(appointment, writerId = ME, keywords = listOf("WELL_PREPARED"), comment = "준비를 잘해 오셨어요")

        val mine = aggregate(ME)
        assertThat(mine.tally.reviewCount).isZero()
        assertThat(mine.keywords).isEmpty()

        val counterpart = aggregate(2)
        assertThat(counterpart.tally.reviewCount).isEqualTo(1)
        assertThat(counterpart.tally.writerCount).isEqualTo(1)
        assertThat(counterpart.keywords.first().let { it.keyword to it.count }).isEqualTo(WELL_PREPARED to 1L)

        // 상대도 쓰면 각자 상대가 쓴 한 건씩만 받는다.
        fixture.review(appointment, writerId = 2, keywords = listOf("COMFORTABLE"))
        assertThat(aggregate(ME).let { it.tally.reviewCount to it.keywords.first().keyword }).isEqualTo(1L to COMFORTABLE)
        assertThat(aggregate(2).let { it.tally.reviewCount to it.keywords.first().keyword }).isEqualTo(1L to WELL_PREPARED)
    }

    @Test
    fun `다른 회원끼리의 약속에 남은 후기는 섞이지 않는다`() {
        val others = fixture.appointment(3, 4)
        fixture.review(others, writerId = 3, keywords = listOf("COMFORTABLE"), comment = "좋았어요")
        fixture.review(others, writerId = 4, keywords = listOf("NEW_PERSPECTIVE"))
        fixture.review(fixture.appointment(2, ME), writerId = 2, keywords = listOf("INDUSTRY_INSIGHT"))

        val stats = aggregate(ME)

        assertThat(stats.tally.reviewCount).isEqualTo(1)
        assertThat(stats.keywords.filter { it.count > 0 }.map { it.keyword }).containsExactly(INDUSTRY_INSIGHT)
        assertThat(aggregate(5).tally.reviewCount).isZero()
    }

    @Test
    fun `작성 기간이 끝나지 않은 약속의 후기는 집계에 들지 않고 기한 정각부터 든다`() {
        // 2027-01-18(월) 19:00 KST 약속. 작성 기한은 2027-01-21(목) 00:00 KST 다.
        val closesAt = Instant.parse("2027-01-20T15:00:00Z")
        val appointment = fixture.appointment(2, ME, meetingAt = Instant.parse("2027-01-18T10:00:00Z"))
        fixture.review(appointment, writerId = 2, keywords = listOf("CLEAR_EXPLANATION"), comment = "설명이 좋았어요")

        listOf(NOW, closesAt.minus(1, ChronoUnit.MICROS)).forEach { now ->
            clock.now = now
            val before = aggregate(ME)
            assertThat(before.tally.reviewCount).describedAs(now.toString()).isZero()
            assertThat(before.keywords).isEmpty()
        }

        clock.now = closesAt
        val after = aggregate(ME)
        assertThat(after.tally.reviewCount).isEqualTo(1)
        assertThat(after.keywords.first().keyword).isEqualTo(CLEAR_EXPLANATION)
    }

    @Test
    fun `약속 시작 시각이 KST 자정 경계의 어느 쪽인지에 따라 같은 시각에도 집계 여부가 갈린다`() {
        // 2027-01-20 12:00 KST 에는 2027-01-17 까지의 약속만 작성 기간이 끝났다. 경계는 2027-01-18 00:00 KST 다.
        val boundary = Instant.parse("2027-01-17T15:00:00Z")
        fixture.review(
            fixture.appointment(2, ME, meetingAt = boundary.minus(1, ChronoUnit.MICROS)),
            writerId = 2,
            keywords = listOf("COMFORTABLE"),
        )
        fixture.review(fixture.appointment(3, ME, meetingAt = boundary), writerId = 3, keywords = listOf("NEW_PERSPECTIVE"))

        val stats = aggregate(ME)

        assertThat(stats.tally.reviewCount).isEqualTo(1)
        assertThat(stats.keywords.first().keyword).isEqualTo(COMFORTABLE)
        // 하루가 지나면 둘 다 든다.
        clock.now = NOW.plus(Duration.ofDays(1))
        assertThat(aggregate(ME).tally.reviewCount).isEqualTo(2)
    }

    @Test
    fun `저장소에 건 조건은 약속마다 작성 기간을 판정한 결과와 같은 후기를 고른다`() {
        // KST 날짜 경계 앞뒤에 약속을 촘촘히 두고, 여러 판정 시각에서 도메인 규칙과 SQL 의 결과를 맞춰 본다.
        val starts =
            listOf("2027-01-15T14:59:59.999999Z", "2027-01-15T15:00:00Z", "2027-01-16T03:00:00Z", "2027-01-16T14:59:59.999999Z")
                .plus(listOf("2027-01-16T15:00:00Z", "2027-01-17T00:00:00Z", "2027-01-17T14:59:59.999999Z", "2027-01-17T15:00:00Z"))
                .map(Instant::parse)
        starts.forEach { start -> fixture.review(fixture.appointment(2, ME, meetingAt = start), writerId = 2) }

        val nows =
            listOf("2027-01-17T14:59:59.999999Z", "2027-01-17T15:00:00Z", "2027-01-18T14:59:59.999999Z", "2027-01-18T15:00:00Z")
                .plus(listOf("2027-01-19T03:00:00Z", "2027-01-19T14:59:59.999999Z", "2027-01-19T15:00:00Z", "2027-01-20T15:00:00Z"))
                .map(Instant::parse)
        val counts =
            nows.map { now ->
                clock.now = now
                val expected =
                    starts.count { start ->
                        CoffeeChatReviewAggregationRule.isAggregatedAt(
                            CoffeeChatReviewType.MET,
                            CoffeeChatReviewPeriod.of(start),
                            now,
                        )
                    }
                assertThat(aggregate(ME).tally.reviewCount).describedAs(now.toString()).isEqualTo(expected.toLong())
                expected
            }
        // 판정 시각이 지나면서 0건에서 전부까지 늘어난다.
        assertThat(counts).isEqualTo(listOf(0, 1, 1, 4, 4, 4, 7, 8))
    }

    @Test
    fun `확정이 아닌 신청에 남은 후기는 집계에 들지 않는다`() {
        val appointment = fixture.appointment(2, ME)
        fixture.review(appointment, writerId = 2, keywords = listOf("COMFORTABLE"), comment = "좋았어요")
        assertThat(aggregate(ME).tally.reviewCount).isEqualTo(1)

        // 지금은 확정을 되돌리는 기능이 없다. 그런 행이 생기더라도 약속이 아니면 세지 않는다.
        fixture.requests.changeStatus(appointment, "WITHDRAWN", NOW, confirmedStartAt = MEETING_AT)
        val stats = aggregate(ME)
        assertThat(stats.tally.reviewCount).isZero()
        assertThat(stats.keywords).isEmpty()
    }

    @Test
    fun `후기 작성 서비스로 쓴 후기와 노쇼 접수가 작성 기간이 끝난 뒤 상대의 집계에만 잡힌다`() {
        val met = fixture.appointment(ME, 2)
        val noShow = fixture.appointment(ME, 3)
        // 2027-01-05(화) 12:00 KST. 기본 약속(2027-01-04 19:00 KST)의 작성 기간 안이다.
        clock.now = Instant.parse("2027-01-05T03:00:00Z")
        reviewService.write(MemberId(ME), CoffeeChatRequestId(met), met(listOf(WELL_PREPARED, COMFORTABLE), "준비를 잘해 오셨어요"))
        reviewService.write(MemberId(2), CoffeeChatRequestId(met), met(listOf(NEW_PERSPECTIVE), null))
        reviewService.write(MemberId(3), CoffeeChatRequestId(noShow), noShow())

        // 작성 기간 중에는 아무에게도 잡히지 않는다.
        listOf(ME, 2L, 3L).forEach { assertThat(aggregate(it).tally.reviewCount).describedAs("member $it").isZero() }

        // 작성 기한(2027-01-07 00:00 KST) 정각부터 잡힌다.
        clock.now = Instant.parse("2027-01-06T15:00:00Z")
        val mine = aggregate(ME)
        assertThat(mine.tally.reviewCount).isEqualTo(1)
        assertThat(mine.tally.writerCount).isEqualTo(1)
        assertThat(mine.keywords.filter { it.count > 0 }.map { it.keyword }).containsExactly(NEW_PERSPECTIVE)
        // 노쇼 접수는 어디에도 없다.
        val second = aggregate(2)
        assertThat(second.tally.reviewCount).isEqualTo(1)
        assertThat(second.keywords.filter { it.count > 0 }.map { it.keyword })
            .containsExactly(WELL_PREPARED, COMFORTABLE)
        assertThat(aggregate(3).tally.reviewCount).isZero()
    }

    // ---------- 공개 기준 ----------

    @Test
    fun `유효한 작성자가 0명 1명 2명이면 응답이 모두 같고 3명째 작성 기간이 끝나는 순간 공개한다`() {
        qa(20)
        val closesAt = Instant.parse("2027-01-20T15:00:00Z")
        // 응답 통계가 움직이지 않도록 모두 내가 보낸 약속으로 둔다.
        val none = get(ME)
        assertReviewsHidden(none)

        fun same(step: String) = assertThat(get(ME)).describedAs(step).isEqualTo(none)

        fixture.review(fixture.appointment(ME, 2), writerId = 2, comment = "첫 만남")
        same("작성자 1명")
        fixture.review(fixture.appointment(ME, 2, meetingAt = MEETING_AT.plus(Duration.ofDays(1))), writerId = 2, comment = "두 번째 만남")
        same("같은 작성자의 두 번째 후기")
        fixture.review(fixture.appointment(ME, 3), writerId = 3, comment = "좋았어요")
        same("작성자 2명")
        fixture.review(fixture.appointment(ME, 4), writerId = 4, type = "NO_SHOW")
        same("노쇼 접수")
        fixture.review(fixture.appointment(ME, 20), writerId = 20, comment = "QA")
        same("QA 계정의 후기")
        fixture.review(fixture.appointment(ME, 5, meetingAt = Instant.parse("2027-01-18T10:00:00Z")), writerId = 5)
        same("작성 기간이 끝나지 않은 후기")
        clock.now = closesAt.minus(1, ChronoUnit.MICROS)
        same("작성 기한 직전")

        clock.now = closesAt
        val disclosed = get(ME)
        assertThat(disclosed.reviewKeywords.reviewCount).isEqualTo(4)
        assertThat(disclosed.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(disclosed.reviewKeywords.keywords.map { it.count }.first()).isEqualTo(4)
        assertThat(disclosed.response).isEqualTo(none.response)
    }

    // ---------- QA 계정 제외 ----------

    @Test
    fun `QA 계정이 보낸 신청만 받았으면 수락·거절·만료·기한 지난 대기가 있어도 분모가 0 이라 비율과 평균이 null 이다`() {
        qa(20)
        qa(21)
        request(20, ME, "CONFIRMED", respondedAfter = Duration.ofHours(2))
        request(21, ME, "REJECTED", respondedAfter = Duration.ofHours(4))
        request(20, ME, "EXPIRED", respondedAfter = Duration.ofDays(7))
        request(21, ME, "PENDING")
        request(20, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1))

        val stats = get(ME).response

        assertThat(stats.settledRequestCount).isZero()
        assertThat(stats.respondedInTimeCount).isZero()
        assertThat(stats.responseRate).isNull()
        assertThat(stats.averageResponseSeconds).isNull()
    }

    @Test
    fun `일반 회원과 QA 계정의 신청이 섞여 있으면 QA 신청은 응답·무응답·평균 응답 시간 어디에도 들지 않는다`() {
        qa(20)
        qa(21, signupEmail = "QA21@DPM.TEST")
        // 일반 회원: 수락(2시간 뒤), 기한이 지난 대기, 철회, 기한이 남은 대기
        request(2, ME, "CONFIRMED", respondedAfter = Duration.ofHours(2))
        request(3, ME, "PENDING")
        request(4, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1))
        request(5, ME, "PENDING", requestedAt = NOW.minus(Duration.ofDays(1)))
        // QA 계정: 거절(10시간 뒤), 수락(20시간 뒤), 만료, 기한이 지난 대기, 철회
        request(20, ME, "REJECTED", respondedAfter = Duration.ofHours(10))
        request(21, ME, "CONFIRMED", respondedAfter = Duration.ofHours(20))
        request(20, ME, "EXPIRED", respondedAfter = Duration.ofDays(7))
        request(21, ME, "PENDING")
        request(20, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1))

        val stats = get(ME).response

        // 일반 회원의 수락 1건과 기한이 지난 대기 1건만 남는다. 기한이 지난 대기는 한 번만 무응답으로 센다.
        assertThat(stats.settledRequestCount).isEqualTo(2)
        assertThat(stats.respondedInTimeCount).isEqualTo(1)
        assertThat(stats.responseRate).isEqualTo(50)
        assertThat(stats.averageResponseSeconds).isEqualTo(7_200)
    }

    @Test
    fun `QA 계정이 쓴 후기만 받았으면 보낸 약속과 받은 약속 어느 쪽이든 후기·작성자 수가 0 이고 키워드는 빈 리스트다`() {
        qa(20)
        qa(21)
        // 내가 받은 약속의 신청자가 QA, 내가 보낸 약속의 받은 회원이 QA
        fixture.review(fixture.appointment(20, ME), writerId = 20, keywords = listOf("COMFORTABLE"), comment = "QA 후기")
        fixture.review(fixture.appointment(ME, 21), writerId = 21, keywords = listOf("WELL_PREPARED"), comment = "QA 후기")

        val stats = aggregate(ME)

        assertThat(stats.tally.reviewCount).isZero()
        assertThat(stats.tally.writerCount).isZero()
        assertThat(stats.keywords).isEmpty()
    }

    @Test
    fun `일반 회원과 QA 계정의 후기가 섞여 있으면 양쪽 방향 모두 QA 후기를 빼고 키워드 비율의 분모도 일반 후기 수다`() {
        qa(20)
        qa(21)
        // 내가 받은 약속: 일반 회원(2)과 QA(20)가 신청자
        fixture.review(fixture.appointment(2, ME), writerId = 2, keywords = listOf("COMFORTABLE"), comment = "편했어요")
        fixture.review(fixture.appointment(20, ME), writerId = 20, keywords = listOf("COMFORTABLE", "NEW_PERSPECTIVE"), comment = "QA")
        // 내가 보낸 약속: 일반 회원(3)과 QA(21)가 받은 회원
        fixture.review(fixture.appointment(ME, 3), writerId = 3, keywords = listOf("WELL_PREPARED"))
        fixture.review(fixture.appointment(ME, 21), writerId = 21, keywords = listOf("INDUSTRY_INSIGHT"), comment = "QA")
        // QA 와의 약속에 내가 쓴 후기는 QA 의 집계다. 내 집계에는 원래 들지 않는다.
        fixture.review(fixture.appointment(ME, 20, meetingAt = MEETING_AT.plus(Duration.ofDays(1))), writerId = ME)

        val stats = aggregate(ME)

        assertThat(stats.tally.reviewCount).isEqualTo(2)
        assertThat(stats.tally.writerCount).isEqualTo(2)
        assertThat(stats.keywords.map { Triple(it.keyword, it.count, it.ratePercent) })
            .containsExactlyInAnyOrder(
                Triple(COMFORTABLE, 1L, 50),
                Triple(WELL_PREPARED, 1L, 50),
                Triple(NEW_PERSPECTIVE, 0L, 0),
                Triple(CLEAR_EXPLANATION, 0L, 0),
                Triple(INDUSTRY_INSIGHT, 0L, 0),
            )
    }

    @Test
    fun `상대가 탈퇴했거나 이전 기수에만 소속된 일반 회원이면 QA 제외와 무관하게 신청과 후기가 그대로 집계된다`() {
        val deepers = fixture.requests.deepers
        // 탈퇴(삭제 표시)한 일반 회원, 이전 기수에만 소속된 일반 회원
        deepers.member(30, part = "SERVER", status = "WITHDRAWN", deleted = true)
        deepers.join(30, CURRENT_COHORT)
        deepers.member(31, part = "SERVER")
        deepers.join(31, PREVIOUS_COHORT)
        // 이전 기수에만 소속됐고 삭제 표시된 QA 계정도 그대로 빠진다.
        deepers.member(32, part = "SERVER", status = "WITHDRAWN", deleted = true, signupEmail = "qa32@dpm.test")
        deepers.join(32, PREVIOUS_COHORT)
        request(30, ME, "REJECTED", respondedAfter = Duration.ofHours(1))
        request(31, ME, "PENDING")
        request(32, ME, "REJECTED", respondedAfter = Duration.ofHours(9))
        fixture.review(fixture.appointment(30, ME), writerId = 30, keywords = listOf("COMFORTABLE"), comment = "탈퇴 전 후기")
        fixture.review(fixture.appointment(ME, 31), writerId = 31, keywords = listOf("NEW_PERSPECTIVE"))
        fixture.review(fixture.appointment(ME, 32), writerId = 32, keywords = listOf("INDUSTRY_INSIGHT"), comment = "QA")

        val stats = get(ME)
        val received = aggregate(ME)

        // 받은 신청: 30 의 거절 1건, 31 의 기한 지난 대기 1건, 후기용으로 넣은 30 과의 확정 약속 1건. QA(32)의 거절은 빠진다.
        assertThat(stats.response.settledRequestCount).isEqualTo(3)
        assertThat(stats.response.respondedInTimeCount).isEqualTo(2)
        assertThat(stats.response.responseRate).isEqualTo(67)
        assertThat(received.tally.reviewCount).isEqualTo(2)
        assertThat(received.tally.writerCount).isEqualTo(2)
        assertThat(received.keywords.filter { it.count > 0 }.map { it.keyword })
            .containsExactlyInAnyOrder(COMFORTABLE, NEW_PERSPECTIVE)
    }

    @Test
    fun `집계 대상이 QA 계정이어도 제외 기준은 상대에게만 걸려 일반 회원의 신청·후기는 남고 QA 끼리의 것은 빠진다`() {
        qa(20)
        qa(21)
        request(2, 20, "REJECTED", respondedAfter = Duration.ofHours(3))
        request(21, 20, "REJECTED", respondedAfter = Duration.ofHours(30))
        fixture.review(fixture.appointment(20, 3), writerId = 3, keywords = listOf("COMFORTABLE"))
        fixture.review(fixture.appointment(20, 21), writerId = 21, keywords = listOf("NEW_PERSPECTIVE"), comment = "QA")

        val stats = get(20)
        val received = aggregate(20)

        assertThat(stats.response.settledRequestCount).isEqualTo(1)
        assertThat(stats.response.respondedInTimeCount).isEqualTo(1)
        assertThat(stats.response.averageResponseSeconds).isEqualTo(10_800)
        assertThat(received.tally.reviewCount).isEqualTo(1)
        assertThat(received.keywords.filter { it.count > 0 }.map { it.keyword }).containsExactly(COMFORTABLE)
    }

    // ---------- 탈퇴한 뒤의 집계 ----------

    @Test
    fun `일반 회원 2명과 QA 계정 1명의 후기는 QA 계정이 탈퇴한 뒤에도 공개되지 않고 일반 회원 3명이 되면 공개된다`() {
        // 표시용 이메일은 일반 주소다. 가입 이메일로만 QA 계정을 판정한다.
        qa(20, signupEmail = "QA20@DPM.TEST")
        jdbc.update("update members set email = 'qa20@example.com' where member_id = 20")
        // 후기 작성 서비스로 쓴다. QA 여부는 서비스가 작성 시점의 회원 행으로 판정해 저장한다.
        val appointments = listOf(2L, 3L, 20L, 4L).associateWith { fixture.appointment(ME, it) }
        clock.now = Instant.parse("2027-01-05T03:00:00Z")
        listOf(2L, 3L, 20L).forEach { write(it, appointments.getValue(it)) }
        clock.now = NOW
        val hidden = get(ME)
        assertReviewsHidden(hidden)
        assertThat(aggregate(ME).tally).isEqualTo(CoffeeChatReceivedReviewTally(reviewCount = 2, writerCount = 2))

        withdraw(20)

        assertThat(get(ME)).isEqualTo(hidden)
        assertThat(aggregate(ME).tally).isEqualTo(CoffeeChatReceivedReviewTally(reviewCount = 2, writerCount = 2))
        assertThat(fixture.reviewCount("writer_member_id = 20 and writer_is_test_account = true")).isEqualTo(1)

        // 세 번째 일반 회원이 쓰면 공개된다. QA 계정의 후기는 건수에도 키워드에도 들지 않는다.
        clock.now = Instant.parse("2027-01-05T04:00:00Z")
        write(4, appointments.getValue(4))
        clock.now = NOW
        val disclosed = get(ME).reviewKeywords
        assertThat(disclosed.reviewCount).isEqualTo(3)
        assertThat(disclosed.writerCount).isEqualTo(3)
        assertThat(disclosed.keywords.first().let { Triple(it.keyword, it.count, it.rate) }).isEqualTo(Triple(COMFORTABLE, 3L, 100))
    }

    @Test
    fun `일반 회원이 탈퇴해도 그 회원이 보낸 신청과 쓴 후기의 통계는 그대로다`() {
        request(5, ME, "REJECTED", respondedAfter = Duration.ofHours(2))
        request(6, ME, "PENDING")
        listOf(2L, 3L, 4L).forEach { fixture.review(fixture.appointment(ME, it), writerId = it, keywords = listOf("NEW_PERSPECTIVE")) }
        // 조회하는 회원(7)은 신청자도 작성자도 아니고 탈퇴하지 않는다. 탈퇴한 회원은 다른 디퍼의 통계를 볼 수 없다.
        fixture.deeper(7)
        val before = get(ME, viewerId = 7)
        assertThat(before.response.settledRequestCount).isEqualTo(2)
        assertThat(before.reviewKeywords.writerCount).isEqualTo(3)

        // 신청자와 작성자가 모두 탈퇴한다.
        (2L..6L).forEach(::withdraw)

        assertThat(get(ME, viewerId = 7)).isEqualTo(before)
    }

    @Test
    fun `QA 계정이 보낸 신청은 탈퇴 전후 모두 응답률과 평균 응답 시간에서 빠진다`() {
        qa(20)
        request(2, ME, "CONFIRMED", respondedAfter = Duration.ofHours(2))
        request(3, ME, "PENDING")
        request(20, ME, "REJECTED", respondedAfter = Duration.ofHours(10))
        request(20, ME, "EXPIRED", respondedAfter = Duration.ofDays(7))
        request(20, ME, "PENDING")
        val before = get(ME)
        assertThat(before.response.settledRequestCount).isEqualTo(2)
        assertThat(before.response.respondedInTimeCount).isEqualTo(1)
        assertThat(before.response.responseRate).isEqualTo(50)
        assertThat(before.response.averageResponseSeconds).isEqualTo(7_200)

        withdraw(20)

        assertThat(get(ME)).isEqualTo(before)
    }

    @Test
    fun `QA 계정이 받은 쪽이면 일반 회원의 것만 세고 양쪽이 QA 계정이면 세지 않으며 양쪽이 탈퇴해도 같다`() {
        qa(20)
        qa(21)
        // 일반 회원(2)이 QA(20)에게, QA(21)가 QA(20)에게 보낸 신청
        request(2, 20, "REJECTED", respondedAfter = Duration.ofHours(3))
        request(21, 20, "REJECTED", respondedAfter = Duration.ofHours(30))
        // QA(20)가 받은 회원이었던 약속과 신청자였던 약속에서 일반 회원과 QA 계정이 쓴 후기
        fixture.review(fixture.appointment(3, 20), writerId = 3)
        fixture.review(fixture.appointment(21, 20), writerId = 21)
        fixture.review(fixture.appointment(20, 21, meetingAt = MEETING_AT.plus(Duration.ofDays(1))), writerId = 21)
        // QA(20)가 일반 회원(3)에게 쓴 후기
        fixture.review(fixture.appointment(20, 3, meetingAt = MEETING_AT.plus(Duration.ofDays(1))), writerId = 20)

        // 탈퇴한 회원의 명함은 조회할 수 없으므로 집계를 직접 읽어 비교한다.
        fun verify(step: String) {
            val received = statsPort.tallyReceivedRequests(MemberId(20), NOW)
            // 일반 회원의 거절 1건(3시간)과 후기용 확정 약속 1건(회원 3)
            assertThat(received.sumOf { it.count }).describedAs(step).isEqualTo(2)
            assertThat(received.single { it.status == CoffeeChatRequestStatus.REJECTED }.timeToStatusChange)
                .describedAs(step)
                .isEqualTo(Duration.ofHours(3))
            assertThat(aggregate(20).tally).describedAs(step).isEqualTo(CoffeeChatReceivedReviewTally(reviewCount = 1, writerCount = 1))
            // 일반 회원 쪽에는 QA 계정이 쓴 후기가 들지 않는다.
            assertThat(aggregate(3).tally).describedAs(step).isEqualTo(CoffeeChatReceivedReviewTally.EMPTY)
            assertThat(aggregate(3).keywords).describedAs(step).isEmpty()
        }

        verify("탈퇴 전")
        withdraw(21)
        verify("신청자·작성자 QA 탈퇴 후")
        withdraw(20)
        verify("양쪽 QA 탈퇴 후")
    }

    // ---------- 집계 범위와 스냅샷 ----------

    @Test
    fun `이전 기수에 받은 신청과 후기도 현재 기수의 것과 함께 누적한다`() {
        // 받은 신청: 현재 기수의 거절 1건, 이전 기수의 거절·기한 지난 대기·확정 1건씩
        request(2, ME, "REJECTED", respondedAfter = Duration.ofHours(1))
        request(3, ME, "REJECTED", respondedAfter = Duration.ofHours(3), cohortId = PREVIOUS_COHORT)
        request(4, ME, "PENDING", cohortId = PREVIOUS_COHORT)
        val receivedBefore = fixture.appointment(5, ME, cohortId = PREVIOUS_COHORT)
        // 받은 후기: 이전 기수에서 내가 받은 신청과 보낸 신청의 약속, 현재 기수의 약속
        fixture.review(receivedBefore, writerId = 5, keywords = listOf("COMFORTABLE"), comment = "이전 기수 후기")
        fixture.review(fixture.appointment(ME, 6, cohortId = PREVIOUS_COHORT), writerId = 6, keywords = listOf("WELL_PREPARED"))
        fixture.review(fixture.appointment(ME, 2), writerId = 2, keywords = listOf("COMFORTABLE"))

        val stats = get(ME)

        assertThat(stats.response.settledRequestCount).isEqualTo(4)
        assertThat(stats.response.respondedInTimeCount).isEqualTo(3)
        assertThat(stats.response.responseRate).isEqualTo(75)
        assertThat(stats.reviewKeywords.reviewCount).isEqualTo(3)
        assertThat(stats.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(stats.reviewKeywords.keywords.filter { it.count > 0 }.map { it.keyword to it.count })
            .containsExactly(COMFORTABLE to 2L, WELL_PREPARED to 1L)
    }

    @Test
    fun `집계 도중 다른 연결이 후기를 커밋해도 한 응답의 후기 수와 키워드 건수는 같은 스냅샷에서 나온다`() {
        listOf(2L, 4L, 5L).forEach { fixture.review(fixture.appointment(it, ME), writerId = it, keywords = listOf("COMFORTABLE")) }
        val late = fixture.appointment(3, ME)
        val isolations = mutableListOf<Int?>()
        // 후기 수를 읽은 뒤 키워드를 읽기 직전에, 이 트랜잭션과 다른 연결로 후기 한 건을 커밋한다.
        val interfered =
            object : CoffeeChatStatsPersistencePort by statsPort {
                override fun countReceivedReviewKeywords(
                    targetId: MemberId,
                    criteria: CoffeeChatReviewAggregationCriteria,
                ): Map<CoffeeChatReviewKeyword, Long> {
                    isolations += TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()
                    CompletableFuture
                        .runAsync { fixture.review(late, writerId = 3, keywords = listOf("COMFORTABLE")) }
                        .get(10, TimeUnit.SECONDS)
                    return statsPort.countReceivedReviewKeywords(targetId, criteria)
                }
            }

        val stats = transactional(CoffeeChatStatsQueryService(businessCards, interfered, clock)).getStats(MemberId(2), MemberId(ME))

        // 서버 기본값에 기대지 않고 서비스가 직접 선언한 격리 수준이다.
        assertThat(isolations).containsExactly(TransactionDefinition.ISOLATION_REPEATABLE_READ)
        assertThat(stats.reviewKeywords.reviewCount).isEqualTo(3)
        assertThat(stats.reviewKeywords.keywords.first().let { it.keyword to it.count }).isEqualTo(COMFORTABLE to 3L)
        assertThat(get(ME).reviewKeywords.reviewCount).isEqualTo(4)
    }

    // ---------- 접근 규칙 ----------

    @Test
    fun `명함을 등록하지 않은 회원은 BUSINESS_CARD-404-01, 현재 기수 활동 회원이 아니면 MEMBER-404-04 다`() {
        val deepers = fixture.requests.deepers
        // 현재 기수 활동 회원이지만 명함 미등록
        fixture.requests.deeper(10, card = false)
        // 명함은 있지만 이전 기수에만 소속, 현재 기수 활동 정지, 탈퇴
        deepers.member(11, part = "SERVER")
        deepers.join(11, PREVIOUS_COHORT)
        deepers.card(11)
        deepers.member(12, part = "SERVER")
        deepers.join(12, CURRENT_COHORT, activity = "INACTIVE")
        deepers.card(12)
        deepers.member(13, part = "SERVER", status = "WITHDRAWN", deleted = true)
        deepers.join(13, CURRENT_COHORT)
        deepers.card(13)
        // 지표가 있어도 대상이 아니면 보여 주지 않는다.
        listOf(10L, 11L, 12L, 13L).forEach {
            request(2, it, "REJECTED", respondedAfter = Duration.ofHours(1))
            fixture.review(fixture.appointment(3, it), writerId = 3)
        }

        assertCode("BUSINESS_CARD-404-01") { get(10) }
        listOf(11L, 12L, 13L, 9_999_999L).forEach { memberId ->
            assertCode("MEMBER-404-04", "member $memberId") { get(memberId) }
        }
    }

    // ---------- 조회 방식 ----------

    @Test
    fun `조회에 쓰는 SQL 수는 신청과 후기가 늘어도 같고 집계는 세 번이다`() {
        request(2, ME, "REJECTED", respondedAfter = Duration.ofHours(1))
        val criteria = CoffeeChatReviewAggregationRule.criteriaAt(NOW)
        // 공개하지 않을 때는 작성자가 0명이든 2명이든 키워드를 읽지 않아 SQL 수가 같다.
        val hidden = selectStatements { get(ME) }
        listOf(3L, 4L).forEach {
            fixture.review(fixture.appointment(it, ME), writerId = it, comment = "좋았어요")
            assertThat(selectStatements { get(ME) }).isEqualTo(hidden)
        }
        fixture.review(fixture.appointment(5, ME), writerId = 5, comment = "좋았어요")
        val disclosed = selectStatements { get(ME) }
        assertThat(disclosed).isEqualTo(hidden + 1)

        // 회원 60명이 각자 신청 4건(수락·거절·무응답·철회)을 보내고 확정 약속마다 키워드 2개와 한 줄 후기를 남긴다.
        seedVolume(firstMemberId = 1_000, members = 60)

        val large = get(ME)
        assertThat(large.response.settledRequestCount).isEqualTo(1 + 60 * 3 + 3)
        assertThat(large.reviewKeywords.reviewCount).isEqualTo(63)
        assertThat(large.reviewKeywords.writerCount).isEqualTo(63)
        assertThat(selectStatements { get(ME) }).isEqualTo(disclosed)
        // 본인 조회는 조회 자격 확인이 없어 SQL 이 더 적다. 같은 조건으로 비교하려고 다른 회원이 조회한다.
        assertThat(selectStatements { get(6, viewerId = 2) }).isEqualTo(hidden)
        // 집계 자체는 메서드마다 한 번, 합쳐서 세 번이다. 나머지는 접근 확인(활성 기수, 프로필 카드, 명함)이다.
        assertThat(selectStatements { statsPort.tallyReceivedRequests(MemberId(ME), NOW) }).isEqualTo(1)
        assertThat(selectStatements { statsPort.tallyReceivedReviews(MemberId(ME), criteria) }).isEqualTo(1)
        assertThat(selectStatements { statsPort.countReceivedReviewKeywords(MemberId(ME), criteria) }).isEqualTo(1)
    }

    @Test
    fun `집계 SQL 은 회원 컬럼으로 시작하는 기존 인덱스로 신청을 찾고 후기는 유니크 키로 찾는다`() {
        request(2, ME, "REJECTED", respondedAfter = Duration.ofHours(1))
        seedVolume(firstMemberId = 1_000, members = 60)
        // 다른 회원끼리의 신청과 후기도 넉넉히 둔다. 표가 작으면 옵티마이저가 인덱스 대신 전체 읽기를 고를 수 있다.
        (1_000L until 1_060L).forEach { memberId ->
            val other = if (memberId == 1_059L) 1_000L else memberId + 1
            request(memberId, other, "REJECTED", respondedAfter = Duration.ofHours(1))
            fixture.review(fixture.appointment(memberId, other), writerId = memberId)
        }
        // 확정된 약속도 다른 회원끼리의 것이 훨씬 많게 둔다. 한 회원이 표의 대부분을 받은 데이터에서는 옵티마이저가
        // 회원 인덱스보다 상태로 시작하는 인덱스나 후기 표 전체 읽기를 더 싸다고 볼 수 있어, 실제 분포(회원 한 명의 몫이 작다)에 맞춘다.
        (1_000L until 1_060L).forEach { memberId ->
            (2L..9L).forEach { step ->
                val appointment = fixture.appointment(memberId, 1_000L + (memberId - 1_000L + step) % 60)
                fixture.review(appointment, writerId = memberId)
            }
        }
        listOf("coffee_chat_requests", "coffee_chat_reviews", "coffee_chat_review_keywords").forEach {
            jdbc.queryForList("analyze table $it")
        }

        val statements = mutableListOf<String>()
        val listener =
            object : ExecuteListener {
                override fun executeStart(ctx: ExecuteContext) {
                    ctx.query()?.let { statements += it.getSQL(ParamType.INLINED) }
                }
            }
        val repository = CoffeeChatStatsRepository(DSL.using(dsl.configuration().derive(listener)))
        val criteria = CoffeeChatReviewAggregationRule.criteriaAt(NOW)
        repository.tallyReceivedRequests(MemberId(ME), NOW)
        repository.tallyReceivedReviews(MemberId(ME), criteria)
        repository.countReceivedReviewKeywords(MemberId(ME), criteria)
        assertThat(statements).hasSize(3)

        val plans = statements.map { sql -> jdbc.queryForList("explain $sql") }
        plans.forEachIndexed { index, plan ->
            println("[864-explain] ${statements[index]}")
            plan.forEach { row ->
                println("[864-explain]   " + listOf("id", "select_type", "table", "type", "key", "ref", "rows", "Extra").joinToString(" | ") { "$it=${row[it]}" })
            }
        }

        fun keysOf(
            plan: List<Map<String, Any?>>,
            table: String,
        ) = plan.filter { it["table"] == table }.map { it["key"]?.toString() }

        // 어느 표도 전체를 읽지 않는다(유니온을 합친 파생 테이블은 제외).
        plans.flatten().filter { it["table"]?.toString()?.startsWith("coffee_chat_") == true }.forEach { row ->
            assertThat(row["type"].toString()).describedAs(row.toString()).isNotIn("ALL", "index")
            assertThat(row["key"]).describedAs(row.toString()).isNotNull()
        }
        // QA 계정은 신청·후기에 저장된 값으로 뺀다. 세 집계 모두 회원 표를 읽지 않는다.
        assertThat(statements).noneMatch { it.contains("members", ignoreCase = true) }
        // 받은 신청 집계: 받은 회원으로 시작하는 인덱스
        assertThat(keysOf(plans[0], "coffee_chat_requests")).hasSize(1).allMatch { it in RECEIVER_INDEXES }
        // 받은 후기 집계: 신청자 쪽과 받은 회원 쪽을 각각 회원으로 시작하는 인덱스로 찾고, 후기는 (신청, 작성자) 유니크 키로 찾는다.
        listOf(plans[1], plans[2]).forEach { plan ->
            val requestKeys = keysOf(plan, "coffee_chat_requests")
            assertThat(requestKeys).hasSize(2)
            assertThat(requestKeys.count { it in REQUESTER_INDEXES }).isEqualTo(1)
            assertThat(requestKeys.count { it in RECEIVER_INDEXES }).isEqualTo(1)
            assertThat(keysOf(plan, "coffee_chat_reviews")).containsExactly(REVIEW_UNIQUE_KEY)
        }
        assertThat(keysOf(plans[2], "coffee_chat_review_keywords")).hasSize(1).doesNotContainNull()
    }

    /**
     * [members] 명이 각자 [ME] 에게 신청 4건(수락·거절·기한 지난 대기·철회)을 보내고, 수락한 약속에 후기를 남긴다.
     * 후기는 키워드 2개와 한 줄 후기가 있다.
     */
    private fun seedVolume(
        firstMemberId: Long,
        members: Int,
    ) {
        (firstMemberId until firstMemberId + members).forEach { memberId ->
            fixture.requests.deepers.member(memberId, part = "SERVER")
            fixture.requests.deepers.join(memberId, CURRENT_COHORT)
            val appointment = fixture.appointment(memberId, ME)
            request(memberId, ME, "REJECTED", respondedAfter = Duration.ofHours(2))
            request(memberId, ME, "PENDING")
            request(memberId, ME, "WITHDRAWN", respondedAfter = Duration.ofHours(1))
            fixture.review(appointment, writerId = memberId, comment = "후기 $memberId", keywords = listOf("COMFORTABLE", "WELL_PREPARED"))
        }
    }

    /** 신청 한 건을 직접 넣는다. 기본 신청 시각은 기준 시각의 15일 전이라 기본 응답 기한(7일)이 이미 지났다. */
    private fun request(
        requesterId: Long,
        receiverId: Long,
        status: String,
        respondedAfter: Duration = Duration.ZERO,
        requestedAt: Instant = OLD,
        responseDueAt: Instant = requestedAt.plus(Duration.ofDays(7)),
        cohortId: Long = CURRENT_COHORT,
    ): Long {
        check(status in CoffeeChatRequestStatus.entries.map { it.name })
        return fixture.requests.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = requestedAt,
            statusChangedAt = requestedAt.plus(respondedAfter),
            responseDueAt = responseDueAt,
            cohortId = cohortId,
        )
    }

    /** 현재 기수 활동 회원이고 명함도 있는 QA 계정. 가입 이메일만 QA 도메인이다. */
    private fun qa(
        memberId: Long,
        signupEmail: String = "qa$memberId@dpm.test",
    ) {
        val deepers = fixture.requests.deepers
        deepers.member(memberId, part = "SERVER", signupEmail = signupEmail)
        deepers.join(memberId, CURRENT_COHORT)
        deepers.card(memberId)
    }

    /** 후기 작성 서비스로 만난 후기를 쓴다. */
    private fun write(
        writerId: Long,
        requestId: Long,
    ) {
        reviewService.write(MemberId(writerId), CoffeeChatRequestId(requestId), met(listOf(COMFORTABLE), null))
    }

    /**
     * 회원이 스스로 탈퇴한다. 삭제 표시, 팀·기수·역할·소셜 연결·비밀번호 정리, 이메일 익명화를 실제 탈퇴 서비스와 저장소가 한다.
     * 데이터를 바꾸지 않는 토큰 정리와 이벤트 발행만 대역이다.
     */
    private fun withdraw(memberId: Long) {
        val queries = stub<MemberQueryService>()
        `when`(queries.getMemberById(MemberId(memberId))).thenAnswer { members.findById(MemberId(memberId)) }
        val withdrawals =
            MemberCommandService(
                memberPersistencePort = members,
                memberQueryService = queries,
                memberTeamService = MemberTeamService(memberTeams, members, defaultTeamId = 0),
                memberCohortService = MemberCohortService(memberCohorts, stub()),
                tokenInjector = stub(),
                refreshTokenInvalidator = stub(),
                memberRoleService = MemberRoleService(memberRoles, stub(), stub(), stub()),
                memberOAuthService = MemberOAuthService(memberOAuths),
                memberCredentialPersistencePort = memberCredentials,
                cohortQueryUseCase = stub(),
                applicationEventPublisher = stub(),
                memberProfileService = stub(),
                activities = stub(),
                approvals = stub(),
            )
        TransactionTemplate(transactionManager).executeWithoutResult { withdrawals.withdraw(MemberId(memberId), MockHttpServletResponse()) }
        // 가입 이메일로는 더 이상 QA 계정인지 알 수 없는 상태가 됐는지 확인한다.
        val signupEmail = jdbc.queryForObject("select signup_email from members where member_id = ?", String::class.java, memberId)
        assertThat(signupEmail).startsWith("withdrawn+$memberId-").endsWith("@withdrawn.local")
        assertThat(jdbc.queryForObject("select deleted_at is not null from members where member_id = ?", Boolean::class.java, memberId)).isTrue()
    }

    private inline fun <reified T : Any> stub(): T = mock(T::class.java)

    /** 직접 조립한 서비스에 운영과 같은 방식으로 @Transactional 선언을 적용한다. */
    private fun transactional(target: CoffeeChatStatsQueryService): CoffeeChatStatsQueryService =
        ProxyFactory(target)
            .apply {
                isProxyTargetClass = true
                addAdvice(TransactionInterceptor(transactionManager, AnnotationTransactionAttributeSource()))
            }.proxy as CoffeeChatStatsQueryService

    private fun get(
        memberId: Long,
        viewerId: Long = memberId.takeIf { it != ME } ?: 2,
    ): CoffeeChatStatsResponse = service.getStats(MemberId(viewerId), MemberId(memberId))

    /**
     * 공개 기준을 걸기 전의 집계. 작성자가 3명 미만이면 응답에는 드러나지 않으므로, 집계 SQL 이 무엇을 세는지는
     * 저장소를 직접 불러 확인한다. 조건은 서비스와 같은 도메인 규칙으로 만든다.
     */
    private fun aggregate(memberId: Long): Aggregate {
        val criteria = CoffeeChatReviewAggregationRule.criteriaAt(clock.now)
        val tally = statsPort.tallyReceivedReviews(MemberId(memberId), criteria)
        val counts = statsPort.countReceivedReviewKeywords(MemberId(memberId), criteria)
        return Aggregate(tally, CoffeeChatReviewKeywordCount.listOf(tally.reviewCount, counts))
    }

    private class Aggregate(
        val tally: CoffeeChatReceivedReviewTally,
        val keywords: List<CoffeeChatReviewKeywordCount>,
    )

    /** 받은 후기의 집계가 공개되지 않은 응답. 건수는 0 이 아니라 null 이다. */
    private fun assertReviewsHidden(response: CoffeeChatStatsResponse) {
        assertThat(response.reviewKeywords.reviewCount).isNull()
        assertThat(response.reviewKeywords.writerCount).isNull()
        assertThat(response.reviewKeywords.keywords).isEmpty()
    }

    /**
     * [block] 이 실행한 SELECT 문 수. 한 트랜잭션은 연결 하나를 쓰므로 그 연결의 세션 상태값(Com_select) 차이로 센다.
     * JPA 와 jOOQ 가 같은 연결을 쓰기 때문에 둘 다 잡힌다. SHOW STATUS 자신은 Com_select 에 들어가지 않는다.
     */
    private fun selectStatements(block: () -> Unit): Long =
        TransactionTemplate(transactionManager).execute {
            val before = comSelect()
            block()
            comSelect() - before
        }!!

    private fun comSelect(): Long = jdbc.queryForObject("show session status like 'Com_select'") { rs, _ -> rs.getLong(2) }!!

    private fun assertCode(
        code: String,
        description: String = code,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .describedAs(description)
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).describedAs(description).isEqualTo(code) }
    }

    companion object {
        private const val ME = 1L

        /** 2027-01-20(수) 12:00 KST. 기본 약속(2027-01-04 19:00 KST)의 작성 기간이 끝난 뒤다. */
        private val NOW: Instant = Instant.parse("2027-01-20T03:00:00Z")

        /** 기준 시각의 15일 전. 기본 응답 기한(7일)이 이미 지났다. */
        private val OLD: Instant = NOW.minus(Duration.ofDays(15))

        private val MEETING_AT: Instant = CoffeeChatReviewMySqlFixture.MEETING_AT

        /** 받은 회원 컬럼으로 시작하는 인덱스. */
        private val RECEIVER_INDEXES =
            setOf("idx_coffee_chat_requests_receiver_cohort_status", "idx_coffee_chat_requests_receiver_confirmed_start")

        /** 신청자 컬럼으로 시작하는 인덱스. */
        private val REQUESTER_INDEXES =
            setOf(
                "idx_coffee_chat_requests_requester_status_receiver",
                "idx_coffee_chat_requests_requester_confirmed_start",
                "uk_coffee_chat_requests_requester_request_key",
            )
        private const val REVIEW_UNIQUE_KEY = "uk_coffee_chat_reviews_request_writer"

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
            CoffeeChatReviewMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
