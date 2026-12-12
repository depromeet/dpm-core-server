package core.it.rollingPaper

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.service.CurrentRollingPaperMemberResolver
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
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
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 참여자 1인 1행 UNIQUE 가 실제 MySQL(JPA save) 에서 정말로 터지는지, 그리고 동시 생성이 409 로 끝나는지 검증한다.
 * (Fake 로는 "JPA save 에서 진짜 DataIntegrityViolationException 이 나는지"를 볼 수 없다.)
 * 엔티티가 IDENTITY 전략이라 save 가 INSERT 를 즉시 실행 → UNIQUE 위반이 save 시점에 잡힌다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperMemberConcurrencyMySqlIntegrationTest {
    @Autowired lateinit var memberPort: RollingPaperMemberPersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private val resolver by lazy { CurrentRollingPaperMemberResolver(memberPort) }

    @BeforeEach
    fun clean() {
        jdbc.execute("delete from rolling_papers")
        jdbc.execute("delete from rolling_paper_members")
    }

    @Test
    fun `같은 회원으로 참여자를 두 번 저장하면 member_id UNIQUE 로 DataIntegrityViolationException 이 난다`() {
        memberPort.save(RollingPaperMember.ofMember(MemberId(100), "aaaaaaaaaaaaaaaa"))

        assertThatThrownBy {
            memberPort.save(RollingPaperMember.ofMember(MemberId(100), "bbbbbbbbbbbbbbbb"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `같은 회원 참여자를 동시에 생성하면 참여자는 한 행이고 실패는 전부 409 충돌이다`() {
        val memberId = MemberId(200)

        val results =
            runConcurrently(2) {
                TransactionTemplate(transactionManager).execute { resolver.getOrCreate(memberId) }
            }

        // 참여자는 정확히 한 행(경합이 있어도 1인 1행 보장)
        val count =
            jdbc.queryForObject("select count(*) from rolling_paper_members where member_id = ?", Int::class.java, memberId.value)!!
        assertThat(count).isEqualTo(1)
        // 적어도 하나는 성공하고, 실패한 요청은 전부 409 참여자 충돌이다(500 아님)
        assertThat(results.count { it.isSuccess }).isGreaterThanOrEqualTo(1)
        results.filter { it.isFailure }.forEach { result ->
            val ex = result.exceptionOrNull()
            assertThat(ex).isInstanceOf(BusinessException::class.java)
            assertThat((ex as BusinessException).getCode().getCode()).isEqualTo("ROLLING_PAPER-409-02")
        }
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

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
