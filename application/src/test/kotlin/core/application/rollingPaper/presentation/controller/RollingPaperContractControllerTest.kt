package core.application.rollingPaper.presentation.controller

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import jakarta.servlet.Filter
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 롤링페이퍼 명세 스텁 계약 테스트.
 * - 9개 경로가 OpenAPI 에 존재하고 501(ROLLING_PAPER-501-01) 응답을 선언한다.
 * - read:member 보유자는 501, 현재 기수 역할이 없는 사람(P-GUEST-OLD)은 403, 익명은 접근 불가.
 * 각 기능 구현 PR 에서 해당 경로의 501 기대를 제거한다.
 */
@SpringJUnitConfig(RollingPaperContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class RollingPaperContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    context.getBean("springSecurityFilterChain", Filter::class.java),
                )
                .build()
    }

    @Test
    fun `read_member 권한이면 모든 명세 API가 501 ROLLING_PAPER-501-01 을 반환한다`() {
        allEndpoints().forEach { request ->
            mvc.perform(authenticated(request, "read:member"))
                .andExpect(status().isNotImplemented)
                .andExpect(jsonPath("$.code").value("ROLLING_PAPER-501-01"))
        }
    }

    @Test
    fun `현재 기수 역할이 없으면 모든 명세 API가 403 이다`() {
        allEndpoints().forEach { request ->
            mvc.perform(authenticated(request)).andExpect(status().isForbidden)
        }
    }

    @Test
    fun `익명은 모든 명세 API에 접근할 수 없다`() {
        allEndpoints().forEach { request ->
            val httpStatus = mvc.perform(request).andReturn().response.status
            assertTrue(httpStatus in listOf(401, 403), "익명 접근이 막히지 않음: $httpStatus")
        }
    }

    @Test
    fun `생성된 OpenAPI에 9개 경로와 501 명세가 포함된다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val expected =
            mapOf(
                "/v3/rolling-papers/event" to "get",
                "/v3/rolling-papers/me/summary" to "get",
                "/v3/rolling-papers/recipients" to "get",
                "/v3/members/{memberId}/rolling-papers" to "get",
                "/v3/rolling-papers/me/received" to "get",
                "/v3/rolling-papers/me/sent" to "get",
                "/v3/rolling-papers" to "post",
                "/v3/rolling-papers/me/received/read" to "patch",
                "/v3/rolling-papers/{rollingPaperId}/reports" to "post",
            )
        expected.forEach { (path, method) ->
            val operation = document.path("paths").path(path).path(method)
            assertTrue(!operation.isMissingNode, "경로 없음: $method $path")
            assertTrue(operation.path("responses").has("501"), "501 응답 없음: $path")
            assertTrue(
                operation.path("responses").path("501").path("description").asText().contains("ROLLING_PAPER-501-01"),
                "501 설명에 코드 없음: $path",
            )
        }
    }

    private fun allEndpoints(): List<MockHttpServletRequestBuilder> =
        listOf(
            get("/v3/rolling-papers/event"),
            get("/v3/rolling-papers/me/summary"),
            get("/v3/rolling-papers/recipients"),
            get("/v3/members/1/rolling-papers"),
            get("/v3/rolling-papers/me/received"),
            get("/v3/rolling-papers/me/sent"),
            json(post("/v3/rolling-papers"), WRITE_BODY),
            patch("/v3/rolling-papers/me/received/read"),
            json(post("/v3/rolling-papers/1/reports"), REPORT_BODY),
        )

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        vararg authorities: String,
        actorMemberId: Long = 1,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(actorMemberId.toString(), null, authorities.map(::SimpleGrantedAuthority)),
            ),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(
        RollingPaperQueryController::class,
        RollingPaperCommandController::class,
        GlobalExceptionHandler::class,
        SwaggerConfig::class,
        SwaggerConvertersConfig::class,
        OperationIdCustomizer::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config : WebMvcConfigurer {
        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver())
        }

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http.csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private companion object {
        const val WRITE_BODY =
            """{"receiverId":2,"stationery":"HOLLY","content":"메리 크리스마스","visibility":"PUBLIC","requestKey":"11111111-1111-1111-1111-111111111111"}"""
        const val REPORT_BODY = """{"reason":"SPAM","detail":null}"""
    }
}
