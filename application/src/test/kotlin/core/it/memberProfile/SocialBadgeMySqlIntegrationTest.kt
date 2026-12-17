package core.it.memberProfile

import core.application.memberProfile.application.service.SocialBadgeCommandService
import core.application.memberProfile.presentation.request.SocialBadgeItemRequest
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [AttendanceMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
@Import(
    core.persistence.memberProfile.repository.SocialBadgeRepository::class,
    core.persistence.memberProfile.repository.SocialBadgeJpaRepository::class,
    SocialBadgeCommandService::class,
)
class SocialBadgeMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var service: SocialBadgeCommandService

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    @MockitoBean lateinit var memberQueries: core.domain.member.port.inbound.MemberQueryUseCase

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @MockitoBean lateinit var roles: core.domain.authorization.port.inbound.RoleQueryUseCase

    @MockitoBean lateinit var notifications: core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase

    private val memberId = MemberId(1L)

    @BeforeEach
    fun fixture() {
        jdbc.execute("delete from social_badges")
        jdbc.execute("delete from member_badge_memberships where member_id in (1, 2)")
        jdbc.execute("delete from members where member_id in (1, 2)")
        jdbc.execute("delete from cohorts where cohort_id = 19")
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (19, '19', true, 0, 0)")
        jdbc.update(
            "insert into members (member_id, name, signup_email, email, part, status, created_at, updated_at) " +
                "values (1, '홍길동', 'member1@example.com', 'member1@example.com', 'SERVER', 'ACTIVE', '2020-01-01', '2020-01-01')",
        )
    }

    @Test
    fun `UNIQUE(member_id, type) 제약 위반 시 예외가 발생한다`() {
        jdbc.update("insert into social_badges (member_id, type, url, created_at, updated_at) values (1, 'GITHUB', 'https://github.com/a', now(6), now(6))")

        org.junit.jupiter.api.Assertions.assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update("insert into social_badges (member_id, type, url, created_at, updated_at) values (1, 'GITHUB', 'https://github.com/b', now(6), now(6))")
        }
    }

    @Test
    fun `PUT 세트 교체 트랜잭션 — 삭제 후 삽입이 한 트랜잭션 안에서 완료된다`() {
        val tx = TransactionTemplate(transactionManager)

        tx.execute {
            service.replaceAll(
                memberId,
                listOf(
                    SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/old"),
                ),
            )
        }

        val result =
            tx.execute {
                service.replaceAll(
                    memberId,
                    listOf(
                        SocialBadgeItemRequest(type = SocialBadgeType.GITHUB, url = "https://github.com/new"),
                        SocialBadgeItemRequest(type = SocialBadgeType.BLOG, url = "https://blog.example.com"),
                    ),
                )
            }

        assertThat(result).isNotNull
        assertThat(result!!.badges).hasSize(2)
        val githubBadge = result.badges.find { it.type == SocialBadgeType.GITHUB }
        assertThat(githubBadge?.url).isEqualTo("https://github.com/new")
        val count = jdbc.queryForObject("select count(*) from social_badges where member_id = 1", Long::class.java)
        assertThat(count).isEqualTo(2L)
    }

    companion object {
        @JvmStatic @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
