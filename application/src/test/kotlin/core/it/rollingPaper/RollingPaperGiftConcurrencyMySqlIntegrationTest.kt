package core.it.rollingPaper

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.CurrentRollingPaperMemberResolver
import core.application.rollingPaper.application.service.RollingPaperGiftService
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.vo.RollingPaperPrincipal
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
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 같은 사람이 같은 requestKey 로 동시에 두 번 만들기를 해도, 둘 다 201(같은 giftId·token)로 끝나고 gift 행은 하나여야 한다.
 * 만들기는 일부러 메서드 트랜잭션을 두지 않으므로(서비스 KDoc 참고), UNIQUE 위반을 잡고 재조회해도 rollback-only 500 이 나지 않는다.
 * Fake 로는 "JPA save 에서 진짜 UNIQUE 위반 → 트랜잭션 오염" 을 재현할 수 없어 실제 MySQL 로만 확인된다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperGiftConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var giftPort: RollingPaperGiftPersistencePort

    @Autowired lateinit var memberPort: RollingPaperMemberPersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    private val cohort = 19L
    private val open = Instant.parse("2026-12-22T00:00:00Z")

    private val service by lazy {
        RollingPaperGiftService(
            rollingPaperGiftPersistencePort = giftPort,
            currentMemberResolver = CurrentRollingPaperMemberResolver(memberPort),
            cohortQueryUseCase = FixedCohort(CohortId(cohort)),
            eventProperties =
                RollingPaperEventProperties(
                    OffsetDateTime.parse("2026-12-20T00:00:00Z").withOffsetSameInstant(ZoneOffset.UTC),
                    OffsetDateTime.parse("2026-12-26T00:00:00Z").withOffsetSameInstant(ZoneOffset.UTC),
                ),
            clock = Clock.fixed(open, ZoneOffset.UTC),
        )
    }

    @BeforeEach
    fun clean() {
        jdbc.execute("delete from rolling_paper_gifts")
        jdbc.execute("delete from rolling_paper_members")
    }

    @Test
    fun `같은 requestKey 로 동시에 두 번 만들기를 해도 둘 다 201 같은 giftId token 이고 gift 는 한 행이다`() {
        // 참여자 경합은 이 테스트의 관심사가 아니므로 미리 한 행 만들어 둔다(getOrCreate 가 조회만 하도록).
        memberPort.save(RollingPaperMember.ofMember(MemberId(1), "a".repeat(16)))
        val principal = RollingPaperPrincipal.Member(MemberId(1))

        val results =
            runConcurrently(2) {
                service.create(principal, "영희", "메리 크리스마스", RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, "same-key")
            }

        // 둘 다 성공(201)
        assertThat(results.all { it.isSuccess }).isTrue()
        // 같은 giftId·token
        assertThat(results.mapNotNull { it.getOrNull()?.giftId }.distinct()).hasSize(1)
        assertThat(results.mapNotNull { it.getOrNull()?.token }.distinct()).hasSize(1)
        // gift 행은 정확히 하나
        val count = requireNotNull(jdbc.queryForObject("select count(*) from rolling_paper_gifts", Int::class.java))
        assertThat(count).isEqualTo(1)
    }

    private fun <T> runConcurrently(
        count: Int,
        task: () -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(count)
        try {
            val futures =
                (0 until count).map {
                    pool.submit(
                        Callable {
                            ready.countDown()
                            start.await()
                            runCatching { task() }
                        },
                    )
                }
            ready.await()
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private class FixedCohort(
        private val active: CohortId,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = active

        override fun getActiveCohortValue(): String = active.value.toString()

        override fun findActiveCohortId(): CohortId = active
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
