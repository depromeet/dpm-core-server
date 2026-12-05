package core.it.rollingPaper

import core.domain.rollingPaper.aggregate.RollingPaperReport
import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.port.outbound.RollingPaperReportConflictException
import core.domain.rollingPaper.port.outbound.RollingPaperReportPersistencePort
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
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

/**
 * 중복 신고 UNIQUE(rolling_paper_id, reporter_id) 가 실제 MySQL(JPA save) 에서 정말로 터지고,
 * 그 충돌만 [RollingPaperReportConflictException] 으로 변환되는지(409-03 근거) 검증한다.
 * 엔티티가 IDENTITY 전략이라 save 가 INSERT 를 즉시 실행 → UNIQUE 위반이 save 시점에 잡힌다(커밋까지 밀리지 않음).
 * 신고는 물리 FK 가 없어 롤페/참여자 행 없이 id 만으로 저장된다(테이블 범위로 격리).
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperReportMySqlIntegrationTest {
    @Autowired lateinit var reportPort: RollingPaperReportPersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun clean() {
        jdbc.execute("delete from rolling_paper_reports")
    }

    @Test
    fun `같은 롤페를 같은 참여자가 다시 신고하면 UNIQUE 충돌이 RollingPaperReportConflictException 으로 변환된다`() {
        reportPort.save(report(paperId = 1, reporterId = 10, reason = RollingPaperReportReason.ABUSE))

        assertThatThrownBy {
            reportPort.save(report(paperId = 1, reporterId = 10, reason = RollingPaperReportReason.SPAM))
        }.isInstanceOf(RollingPaperReportConflictException::class.java)

        val count = jdbc.queryForObject("select count(*) from rolling_paper_reports", Int::class.java)!!
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun `다른 참여자가 같은 롤페를 신고하거나 같은 참여자가 다른 롤페를 신고하면 충돌이 아니다`() {
        reportPort.save(report(paperId = 1, reporterId = 10, reason = RollingPaperReportReason.ABUSE))

        assertThatCode {
            reportPort.save(report(paperId = 1, reporterId = 11, reason = RollingPaperReportReason.ABUSE)) // 다른 신고자, 같은 롤페
            reportPort.save(report(paperId = 2, reporterId = 10, reason = RollingPaperReportReason.ABUSE)) // 같은 신고자, 다른 롤페
        }.doesNotThrowAnyException()

        val count = jdbc.queryForObject("select count(*) from rolling_paper_reports", Int::class.java)!!
        assertThat(count).isEqualTo(3)
    }

    @Test
    fun `직접 입력 사유는 detail 을 저장하고 그 외 사유는 detail 이 null 로 저장된다`() {
        reportPort.save(report(paperId = 1, reporterId = 10, reason = RollingPaperReportReason.ETC, detail = "  욕설  "))
        reportPort.save(report(paperId = 2, reporterId = 10, reason = RollingPaperReportReason.ABUSE, detail = "버려짐"))

        val etcDetail = jdbc.queryForObject("select detail from rolling_paper_reports where rolling_paper_id = 1", String::class.java)
        val abuseDetail = jdbc.queryForObject("select detail from rolling_paper_reports where rolling_paper_id = 2", String::class.java)
        assertThat(etcDetail).isEqualTo("욕설")
        assertThat(abuseDetail).isNull()
    }

    private fun report(
        paperId: Long,
        reporterId: Long,
        reason: RollingPaperReportReason,
        detail: String? = null,
    ): RollingPaperReport =
        RollingPaperReport.create(
            rollingPaperId = RollingPaperId(paperId),
            reporterId = RollingPaperMemberId(reporterId),
            reason = reason,
            detail = detail,
        )

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
