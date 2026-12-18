package core.it.rollingPaper

import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.CurrentRollingPaperMemberResolver
import core.application.rollingPaper.application.service.RollingPaperGiftService
import core.application.rollingPaper.application.service.RollingPaperParticipantAssembler
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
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
import org.springframework.context.ApplicationEventPublisher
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

    @Autowired lateinit var rollingPaperPort: RollingPaperPersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    private val cohort = 19L
    private val open = Instant.parse("2026-12-22T00:00:00Z")

    // 이 테스트는 만들기(create)만 검증하므로 조립기·이벤트 경로는 타지 않는다. 미사용 의존성은 호출 시 던지는 스텁으로 채운다.
    private val service by lazy {
        RollingPaperGiftService(
            rollingPaperGiftPersistencePort = giftPort,
            rollingPaperPersistencePort = rollingPaperPort,
            rollingPaperMemberPersistencePort = memberPort,
            currentMemberResolver = CurrentRollingPaperMemberResolver(memberPort),
            participantAssembler =
                RollingPaperParticipantAssembler(memberPort, UnusedMemberQuery, UnusedExternalPort, UnusedRecipientPort),
            cohortQueryUseCase = FixedCohort(CohortId(cohort)),
            eventProperties =
                RollingPaperEventProperties(
                    OffsetDateTime.parse("2026-12-20T00:00:00Z").withOffsetSameInstant(ZoneOffset.UTC),
                    OffsetDateTime.parse("2026-12-26T00:00:00Z").withOffsetSameInstant(ZoneOffset.UTC),
                ),
            eventPublisher = ApplicationEventPublisher { },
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

    /** 만들기 경로는 조립기를 쓰지 않는다. 조립기 생성에만 필요한 미사용 의존성(호출되면 실패하도록 둔다). */
    private object UnusedMemberQuery : MemberQueryUseCase {
        override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberById(memberId: MemberId): Member = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("만들기 경로 미사용")

        override fun getAll(): List<Member> = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("만들기 경로 미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("만들기 경로 미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("만들기 경로 미사용")
    }

    private object UnusedExternalPort : ExternalMemberPersistencePort {
        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = throw NotImplementedError("만들기 경로 미사용")

        override fun findById(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("만들기 경로 미사용")

        override fun save(externalMember: ExternalMember): ExternalMember = throw NotImplementedError("만들기 경로 미사용")

        override fun findLockedByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ): ExternalMember? = throw NotImplementedError("만들기 경로 미사용")

        override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("만들기 경로 미사용")

        override fun findByIdForShare(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("만들기 경로 미사용")

        override fun hardDelete(id: ExternalMemberId): Unit = throw NotImplementedError("만들기 경로 미사용")
    }

    private object UnusedRecipientPort : RollingPaperRecipientPersistencePort {
        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = throw NotImplementedError("만들기 경로 미사용")

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean = throw NotImplementedError("만들기 경로 미사용")

        override fun findRecipients(cohortId: CohortId) = throw NotImplementedError("만들기 경로 미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ) = throw NotImplementedError("만들기 경로 미사용")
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
