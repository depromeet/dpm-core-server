package core.application.member.presentation.controller

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import jakarta.servlet.Filter
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 디퍼 프로필 카드 API 계약 테스트.
 * - read:member 보유자만 접근(2xx), 현재 기수 역할이 없는 사람(P-GUEST-OLD)은 403, 익명은 접근 불가.
 * - OpenAPI 에 경로와 404(MEMBER-404-04) 가 선언되는지 확인.
 */
@SpringJUnitConfig(MemberProfileCardContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class MemberProfileCardContractControllerTest {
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
    fun `프로필 조회는 read_member 로 2xx 다`() {
        mvc.perform(authenticated(profileEndpoint(), "read:member")).andExpect(status().is2xxSuccessful)
    }

    @Test
    fun `현재 기수 역할이 없으면 403 이다`() {
        mvc.perform(authenticated(profileEndpoint())).andExpect(status().isForbidden)
    }

    @Test
    fun `익명은 접근할 수 없다`() {
        val httpStatus = mvc.perform(profileEndpoint()).andReturn().response.status
        assertTrue(httpStatus in listOf(401, 403), "익명 접근이 막히지 않음: $httpStatus")
    }

    @Test
    fun `OpenAPI에 프로필 경로와 404가 선언된다`() {
        val document =
            mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val operation = document.path("paths").path("/v3/members/{memberId}/profile").path("get")
        assertTrue(!operation.isMissingNode, "프로필 경로 없음")
        assertTrue(operation.path("responses").has("200"), "200 응답 없음")
        assertTrue(operation.path("responses").has("403"), "403 응답 없음")
        assertTrue(operation.path("responses").has("404"), "404 응답 없음")
        assertTrue(
            operation.path("responses").path("404").path("description").asText().contains("MEMBER-404-04"),
            "404 설명에 코드 없음",
        )
    }

    private fun profileEndpoint(): MockHttpServletRequestBuilder = get("/v3/members/1/profile")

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
        MemberProfileCardController::class,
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
        @Bean
        fun memberProfileCardQueryService(): MemberProfileCardQueryService = mock(MemberProfileCardQueryService::class.java)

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
}
