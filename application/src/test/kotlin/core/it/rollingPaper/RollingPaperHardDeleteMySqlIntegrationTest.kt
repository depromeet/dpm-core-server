package core.it.rollingPaper

import core.domain.authorization.port.inbound.RoleQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import core.persistence.member.repository.MemberRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 회원 영구 삭제 시 롤링페이퍼 처리(Risk F)를 실제 MySQL 에서 검증한다.
 * 받은 롤페와 내 참여자 행은 지우고, 보낸 롤페는 남겨 작성자를 '알 수 없는 디퍼'로 익명화한다.
 * 롤페 이력이 없는 회원도 오류 없이 삭제된다. (무거운 회원 픽스처를 건드리지 않도록 롤페 전용 최소 픽스처를 쓴다.)
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [AttendanceMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(MemberRepository::class)
class RollingPaperHardDeleteMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var members: MemberRepository

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    @MockitoBean lateinit var memberQueries: core.domain.member.port.inbound.MemberQueryUseCase

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @MockitoBean lateinit var roles: RoleQueryUseCase

    @MockitoBean lateinit var notifications: SentSessionNotificationCommandUseCase

    @BeforeEach
    fun clean() {
        jdbc.execute("delete from rolling_paper_reports")
        jdbc.execute("delete from rolling_papers")
        jdbc.execute("delete from rolling_paper_members")
        jdbc.execute("delete from members")
    }

    private fun member(id: Long) {
        jdbc.update(
            "insert into members (member_id, name, signup_email, status, created_at) values (?, ?, ?, 'ACTIVE', now(6))",
            id,
            "회원$id",
            "m$id@example.com",
        )
    }

    @Test
    fun `받은 롤페와 내 참여자 행은 지우고 보낸 롤페는 남겨 작성자를 익명화한다`() {
        member(1)
        member(2)
        jdbc.update("insert into rolling_paper_members (rolling_paper_member_id, member_id, invite_slug, created_at) values (501, 1, 'slug-member-0001', now(6))")
        jdbc.update("insert into rolling_paper_members (rolling_paper_member_id, member_id, invite_slug, created_at) values (502, 2, 'slug-member-0002', now(6))")
        jdbc.update(
            "insert into rolling_papers (rolling_paper_id, sender_id, receiver_id, cohort_id, stationery, visibility, content, request_key, created_at) " +
                "values (601, 502, 501, 19, 'HOLLY', 'PUBLIC', '받은 글', 'rk-recv', now(6))",
        )
        jdbc.update(
            "insert into rolling_papers (rolling_paper_id, sender_id, receiver_id, cohort_id, stationery, visibility, content, request_key, created_at) " +
                "values (602, 501, 502, 19, 'HOLLY', 'PUBLIC', '보낸 글', 'rk-sent', now(6))",
        )
        // 신고(#772): 내가 받은 글(601)에 달린 신고 + 내 참여자(501)가 한 신고는 지워지고, 그 외는 남아야 한다.
        jdbc.update("insert into rolling_paper_reports (rolling_paper_report_id, rolling_paper_id, reporter_id, reason, created_at) values (701, 601, 502, 'ABUSE', now(6))")
        jdbc.update("insert into rolling_paper_reports (rolling_paper_report_id, rolling_paper_id, reporter_id, reason, created_at) values (702, 999, 501, 'SPAM', now(6))")
        jdbc.update("insert into rolling_paper_reports (rolling_paper_report_id, rolling_paper_id, reporter_id, reason, created_at) values (703, 602, 502, 'ABUSE', now(6))")

        TransactionTemplate(transactionManager).execute { members.hardDeleteById(MemberId(1)) }

        // 받은 글(601)과 내 참여자 행(501)은 사라진다
        assertThat(count("rolling_papers", "rolling_paper_id", 601)).isZero()
        assertThat(count("rolling_paper_members", "rolling_paper_member_id", 501)).isZero()
        // 보낸 글(602)은 남고(작성자 참여자 dangling → '알 수 없는 디퍼'), 받는 참여자(502)는 보존된다
        assertThat(count("rolling_papers", "rolling_paper_id", 602)).isOne()
        assertThat(count("rolling_paper_members", "rolling_paper_member_id", 502)).isOne()
        assertThat(count("members", "member_id", 1)).isZero()
        // 받은 글 신고(701)·내가 한 신고(702)는 지워지고, 남의 신고(703, 남는 보낸 글 대상)는 보존된다
        assertThat(count("rolling_paper_reports", "rolling_paper_report_id", 701)).isZero()
        assertThat(count("rolling_paper_reports", "rolling_paper_report_id", 702)).isZero()
        assertThat(count("rolling_paper_reports", "rolling_paper_report_id", 703)).isOne()
    }

    @Test
    fun `참여자 이력이 없는 회원도 롤페 처리 중 오류 없이 삭제된다`() {
        member(3)

        TransactionTemplate(transactionManager).execute { members.hardDeleteById(MemberId(3)) }

        assertThat(count("members", "member_id", 3)).isZero()
    }

    private fun count(
        table: String,
        column: String,
        value: Long,
    ) = jdbc.queryForObject("select count(*) from $table where $column = ?", Long::class.java, value)!!

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
