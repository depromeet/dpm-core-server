package core.application.memberProfile.place.presentation.controller

import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.memberProfile.place.application.exception.NaverApiCallFailedException
import core.application.memberProfile.place.application.exception.PlaceQueryMissingException
import core.application.memberProfile.place.application.exception.PlaceQuotaExceededException
import core.application.memberProfile.place.application.service.PlaceQueryService
import core.application.memberProfile.place.presentation.response.PlaceItemResponse
import core.application.memberProfile.place.presentation.response.PlacesResponse
import jakarta.servlet.Filter
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.`when`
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
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 장소 검색 API 계약 테스트.
 * - 인증된 사용자만 호출 가능(isAuthenticated). 미인증은 401/403.
 * - query 파라미터가 blank 이면 400(PlaceQueryMissingException).
 * - 정상 검색 시 200 + places 배열.
 * - 쿼터 초과(429)·NCloud 오류(502)가 올바른 HTTP 상태로 변환된다.
 */
@SpringJUnitConfig(PlaceQueryContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class PlaceQueryContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var placeQueryService: PlaceQueryService

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        reset(placeQueryService)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    context.getBean("springSecurityFilterChain", Filter::class.java),
                )
                .build()
    }

    @Test
    fun `GET v1 places search query=마루360 — 200과 places 배열 반환`() {
        `when`(placeQueryService.search("마루360")).thenReturn(
            PlacesResponse(
                places =
                    listOf(
                        PlaceItemResponse(
                            name = "마루360",
                            address = "서울 강남구 테헤란로 427",
                            naverMapUrl = "https://map.naver.com/p/entry/place/1234",
                        ),
                    ),
            ),
        )

        mvc.perform(authenticated(get("/v1/places/search").param("query", "마루360")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.places").isArray)
            .andExpect(jsonPath("$.data.places[0].name").value("마루360"))
    }

    @Test
    fun `GET v1 places search query 빈 문자열 — 400`() {
        `when`(placeQueryService.search("")).thenThrow(PlaceQueryMissingException())

        mvc.perform(authenticated(get("/v1/places/search").param("query", "")))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `미인증 요청 — 401 또는 403`() {
        val httpStatus =
            mvc.perform(get("/v1/places/search").param("query", "마루360"))
                .andReturn().response.status
        assertTrue(httpStatus in listOf(401, 403), "미인증 접근이 막히지 않음: $httpStatus")
    }

    @Test
    fun `서비스에서 PlaceQuotaExceededException — 429`() {
        `when`(placeQueryService.search("마루360")).thenThrow(PlaceQuotaExceededException())

        mvc.perform(authenticated(get("/v1/places/search").param("query", "마루360")))
            .andExpect(status().isTooManyRequests)
    }

    @Test
    fun `서비스에서 NaverApiCallFailedException — 502`() {
        `when`(placeQueryService.search("마루360")).thenThrow(NaverApiCallFailedException())

        mvc.perform(authenticated(get("/v1/places/search").param("query", "마루360")))
            .andExpect(status().isBadGateway)
    }

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        vararg authorities: String,
        actorMemberId: Long = 1,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(actorMemberId.toString(), null, authorities.map { org.springframework.security.core.authority.SimpleGrantedAuthority(it) }),
            ),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(
        PlaceQueryController::class,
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
        fun placeQueryService(): PlaceQueryService = mock(PlaceQueryService::class.java)

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http.csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }
}
