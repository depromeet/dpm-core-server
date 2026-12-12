package core.it.rollingPaper

import core.application.common.exception.BusinessException
import core.application.refreshToken.application.exception.TokenInvalidException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.service.CurrentRollingPaperMemberResolver
import core.application.rollingPaper.application.service.RollingPaperCommandService
import core.application.rollingPaper.application.service.RollingPaperLoginService
import core.application.rollingPaper.application.service.RollingPaperSessionService
import core.application.security.oauth.token.JwtTokenInjector
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.oauth.token.JwtTokenResolver
import core.application.security.properties.SecurityProperties
import core.application.security.properties.TokenProperties
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.member.enums.OAuthProvider
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import core.domain.security.oauth.dto.OAuthAttributes
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.persistence.externalMember.repository.ExternalMemberRefreshTokenRepository
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMemberMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(ExternalMemberRefreshTokenRepository::class)
class RollingPaperWithdrawalMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var participants: RollingPaperMemberPersistencePort

    @Autowired lateinit var externals: ExternalMemberPersistencePort

    @Autowired lateinit var tokens: ExternalMemberRefreshTokenPersistencePort

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private inline fun <reified T> mock(): T = Mockito.mock(T::class.java)

    private val tx by lazy { TransactionTemplate(transactionManager) }
    private val properties = TokenProperties(Base64.getEncoder().encodeToString(ByteArray(64)), TokenProperties.ExpirationTime(600, 3600))
    private val provider = JwtTokenProvider(properties, mock())
    private val socialId = UUID.randomUUID().toString()
    private val attributes =
        object : OAuthAttributes {
            override fun getExternalId() = socialId

            override fun getProvider() = OAuthProvider.KAKAO

            override fun getEmail() = "guest@example.com"

            override fun getName() = "guest"
        }
    private val commands by lazy {
        RollingPaperCommandService(
            mock(),
            participants,
            externals,
            tokens,
            mock(),
            CurrentRollingPaperMemberResolver(participants),
            mock(),
            mock(),
            mock(),
            mock(),
            Clock.systemUTC(),
        )
    }

    private fun <T : Any> inTransaction(action: () -> T): T = requireNotNull(tx.execute { action() })

    private fun login() =
        requireNotNull(
            TransactionTemplate(transactionManager).apply {
                isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
            }.execute {
                RollingPaperLoginService(externals, tokens, provider, properties).handleLoginSuccess(attributes, null)
            },
        )

    private fun withdraw(principal: RollingPaperPrincipal) {
        tx.executeWithoutResult { commands.withdrawExternalMember(principal) }
    }

    private fun reissue(
        token: String,
        tokenStore: ExternalMemberRefreshTokenPersistencePort = tokens,
    ) = inTransaction {
        val request = MockHttpServletRequest().apply { addHeader("Authorization", "Bearer $token") }
        val sessions = RollingPaperSessionService(externals, tokenStore, provider, JwtTokenResolver(), mock(), properties, mock())
        sessions.reissue(request, MockHttpServletResponse())
    }

    @Test
    fun `탈퇴한 외부인 쿠키를 만료시키고 숫자 ID가 같은 코어 쿠키는 유지한다`() {
        val account = login()
        val id = account.externalMemberId
        val principal = RollingPaperPrincipal.External(id)
        val injector = JwtTokenInjector(properties, SecurityProperties("/logout", SecurityProperties.Cookie("", true, true)))
        val sessions = RollingPaperSessionService(externals, tokens, provider, JwtTokenResolver(), injector, properties, mock())
        val request = MockHttpServletRequest()
        val response = MockHttpServletResponse()
        val memberToken = provider.generateAccessToken(id.value.toString(), null)
        request.setCookies(Cookie("refreshToken", account.refreshToken), Cookie("accessToken", memberToken))

        withdraw(principal)
        sessions.clearWithdrawnCookies(principal, request, response)

        assertThat(response.getCookie("refreshToken")?.maxAge).isZero()
        assertThat(response.getCookie("accessToken")).isNull()
    }

    @Test
    fun `회원 토큰은 같은 숫자의 외부인 계정을 삭제할 수 없다`() {
        val account = login()
        val error =
            assertThrows<BusinessException> {
                withdraw(RollingPaperPrincipal.Member(MemberId(account.externalMemberId.value)))
            }
        assertThat(error.getCode()).isEqualTo(RollingPaperExceptionCode.EXTERNAL_MEMBER_NOT_FOUND)
        assertThat(externals.findById(account.externalMemberId)).isNotNull()
    }

    @Test
    fun `탈퇴하면 받은 글과 신고 및 세션을 정리하고 재가입한 계정과 기존 참여자를 분리한다`() {
        val account = login()
        val id = account.externalMemberId
        val session = reissue(account.refreshToken)
        assertThat(provider.getSubjectType(session.accessToken)).isEqualTo(SubjectType.EXTERNAL_MEMBER)
        val resolver = CurrentRollingPaperMemberResolver(participants)
        val me = inTransaction { resolver.getOrCreate(id) }
        val other = inTransaction { resolver.getOrCreate(MemberId(id.value)) }
        val sender = requireNotNull(me.id).value
        val receiver = requireNotNull(other.id).value
        val received = paper(receiver, sender)
        val sent = paper(sender, receiver, received)
        report(received, sender)
        report(sent, receiver)

        withdraw(RollingPaperPrincipal.External(id))

        assertThat(externals.findById(id)).isNull()
        assertThat(participants.findByInviteSlug(me.inviteSlug)).isNull()
        assertThrows<BusinessException> { inTransaction { resolver.getOrCreate(id) } }
        assertThat(participants.findByMemberId(MemberId(id.value))).isNotNull()
        assertThat(count("rolling_papers", "rolling_paper_id", received)).isZero()
        assertThat(count("rolling_papers", "rolling_paper_id", sent)).isOne()
        assertThat(count("rolling_paper_reports", "rolling_paper_id", received)).isZero()
        assertThat(count("rolling_paper_reports", "rolling_paper_id", sent)).isOne()
        assertThat(count("refresh_tokens", "external_member_id", id.value)).isZero()
        assertThrows<TokenInvalidException> { reissue(session.refreshToken) }

        val fresh = login()
        assertThat(fresh.externalMemberId).isNotEqualTo(id)
        assertThat(participants.findByExternalMemberId(fresh.externalMemberId)).isNull()
    }

    @Test
    fun `이전 버전에서 소프트 삭제한 계정도 새 ID로 재가입한다`() {
        val account = login()
        jdbc.update("update external_members set deleted_at = now() where external_member_id = ?", account.externalMemberId.value)
        assertThat(login().externalMemberId).isNotEqualTo(account.externalMemberId)
        assertThrows<TokenInvalidException> { reissue(account.refreshToken) }
    }

    @Test
    fun `토큰 확인 직후 탈퇴가 커밋되면 진행 중인 재발급도 거절한다`() {
        val account = login()
        val checked = CountDownLatch(1)
        val deleted = CountDownLatch(1)
        val paused =
            object : ExternalMemberRefreshTokenPersistencePort by tokens {
                override fun findExternalMemberIdByTokenHashIfNotRotated(
                    tokenHash: String,
                    now: java.time.Instant,
                ) = tokens.findExternalMemberIdByTokenHashIfNotRotated(tokenHash, now).also {
                    checked.countDown()
                    check(deleted.await(10, TimeUnit.SECONDS))
                }
            }
        val refresh =
            CompletableFuture.supplyAsync {
                assertThrows<TokenInvalidException> { reissue(account.refreshToken, paused) }
            }
        try {
            check(checked.await(10, TimeUnit.SECONDS))
            withdraw(RollingPaperPrincipal.External(account.externalMemberId))
        } finally {
            deleted.countDown()
        }
        refresh.get(10, TimeUnit.SECONDS)
        assertThat(count("refresh_tokens", "external_member_id", account.externalMemberId.value)).isZero()
    }

    private fun paper(
        sender: Long,
        receiver: Long,
        replyTo: Long? = null,
    ): Long {
        val key = UUID.randomUUID().toString()
        jdbc.update(
            "insert into rolling_papers (sender_id, receiver_id, cohort_id, stationery, visibility, content, request_key, reply_to_id, created_at) " +
                "values (?, ?, 19, 'HOLLY', 'PUBLIC', 'test', ?, ?, now(6))",
            sender,
            receiver,
            key,
            replyTo,
        )
        return requireNotNull(jdbc.queryForObject("select rolling_paper_id from rolling_papers where request_key = ?", Long::class.java, key))
    }

    private fun report(
        paper: Long,
        reporter: Long,
    ) {
        jdbc.update(
            "insert into rolling_paper_reports (rolling_paper_id, reporter_id, reason, created_at) values (?, ?, 'SPAM', now(6))",
            paper,
            reporter,
        )
    }

    private fun count(
        table: String,
        column: String,
        id: Long,
    ) = requireNotNull(jdbc.queryForObject("select count(*) from $table where $column = ?", Long::class.java, id))

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
