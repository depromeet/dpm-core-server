package core.application.notification.inbox.presentation.controller

import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.notification.inbox.application.service.InboxNotificationReadService
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.FakeInboxNotificationPersistencePort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.domain.member.vo.MemberId
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.apache.catalina.connector.Connector
import org.apache.catalina.startup.Tomcat
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.DispatcherServlet
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Instant

/**
 * 읽음 처리 응답이 실제 HTTP 에서 어떻게 나가는지 내장 서버로 확인한다.
 *
 * 컨트롤러는 `CustomResponse.noContent()` 를 돌려주고 [CustomResponseStatusAspect] 가 응답 상태를 204 로 바꾼다.
 * 204 응답의 본문은 서블릿 컨테이너가 내보내지 않으므로 클라이언트는 빈 본문을 받는다. MockMvc 로는 이 동작이 보이지 않는다.
 */
class InboxNotificationReadHttpResponseTest {
    private val http = HttpClient.newHttpClient()
    private lateinit var port: FakeInboxNotificationPersistencePort

    @BeforeEach
    fun reset() {
        port = context.getBean(FakeInboxNotificationPersistencePort::class.java)
        port.clear()
    }

    @Test
    fun `읽음 처리 성공은 본문 없는 204 로 응답하고 다시 요청해도 같다`() {
        port.insertIfAbsent(listOf(MemberId(1)), draft(occurredAt = NOW, dedupKey = "k1"), NOW)

        repeat(2) {
            val response = patchRead(notificationId = "1", memberId = 1)

            assertThat(response.statusCode()).isEqualTo(204)
            assertThat(response.body()).isEmpty()
        }
        assertThat(port.all().single().readAt).isEqualTo(NOW)
    }

    @Test
    fun `읽을 수 없는 알림과 잘못된 ID 는 오류 코드가 담긴 본문과 함께 응답한다`() {
        port.insertIfAbsent(listOf(MemberId(2)), draft(occurredAt = NOW, dedupKey = "k1"), NOW)

        val others = patchRead(notificationId = "1", memberId = 1)
        val invalid = patchRead(notificationId = "wrong", memberId = 1)

        assertThat(others.statusCode()).isEqualTo(404)
        assertThat(others.body()).contains("NOTIFICATION-404-02")
        assertThat(invalid.statusCode()).isEqualTo(400)
        assertThat(invalid.body()).contains("GLOBAL-400-01")
        assertThat(port.all().single().readAt).isNull()
    }

    private fun patchRead(
        notificationId: String,
        memberId: Long,
    ): HttpResponse<String> =
        http.send(
            HttpRequest.newBuilder(
                URI("http://$LOOPBACK:${tomcat.connector.localPort}/v1/notifications/inbox/$notificationId/read"),
            )
                .method("PATCH", HttpRequest.BodyPublishers.noBody())
                .header(MEMBER_HEADER, memberId.toString())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity(proxyTargetClass = true)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(
        CustomResponseStatusAspect::class,
        InboxNotificationCommandController::class,
        InboxNotificationReadService::class,
        GlobalExceptionHandler::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config : WebMvcConfigurer {
        @Bean fun port(): FakeInboxNotificationPersistencePort = FakeInboxNotificationPersistencePort()

        @Bean fun clock(): MutableClock = MutableClock(NOW)

        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver())
        }

        // 인증 필터 대신 요청 헤더의 회원 ID 로 로그인 상태를 만든다. 인증 자체는 계약 테스트가 검증한다.
        override fun addInterceptors(registry: InterceptorRegistry) {
            registry.addInterceptor(
                object : HandlerInterceptor {
                    override fun preHandle(
                        request: HttpServletRequest,
                        response: HttpServletResponse,
                        handler: Any,
                    ): Boolean {
                        SecurityContextHolder.getContext().authentication =
                            UsernamePasswordAuthenticationToken(request.getHeader(MEMBER_HEADER), null, emptyList())
                        return true
                    }

                    override fun afterCompletion(
                        request: HttpServletRequest,
                        response: HttpServletResponse,
                        handler: Any,
                        ex: Exception?,
                    ) {
                        SecurityContextHolder.clearContext()
                    }
                },
            )
        }
    }

    companion object {
        private const val MEMBER_HEADER = "X-Test-Member-Id"
        private const val LOOPBACK = "127.0.0.1"
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")

        @JvmStatic
        @TempDir
        lateinit var baseDir: Path

        private lateinit var tomcat: Tomcat
        private lateinit var context: AnnotationConfigWebApplicationContext

        @JvmStatic
        @BeforeAll
        fun start() {
            context = AnnotationConfigWebApplicationContext().apply { register(Config::class.java) }
            tomcat = Tomcat().apply { setBaseDir(baseDir.toString()) }
            // 빈 포트를 루프백에만 연다. 열지 못하면 조용히 넘어가지 않고 여기서 실패하게 한다.
            tomcat.connector =
                Connector().apply {
                    port = 0
                    setProperty("address", LOOPBACK)
                    throwOnFailure = true
                }
            val servletContext = tomcat.addContext("", baseDir.toString())
            Tomcat.addServlet(servletContext, "dispatcher", DispatcherServlet(context)).loadOnStartup = 1
            servletContext.addServletMappingDecoded("/", "dispatcher")
            tomcat.start()
        }

        @JvmStatic
        @AfterAll
        fun stop() {
            tomcat.stop()
            tomcat.destroy()
        }
    }
}
