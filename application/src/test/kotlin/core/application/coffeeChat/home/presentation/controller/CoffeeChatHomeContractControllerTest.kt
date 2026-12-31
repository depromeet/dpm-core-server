package core.application.coffeeChat.home.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatHomeTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.domain.member.enums.MemberPart
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.configuration.SpringDocJacksonKotlinModuleConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.converter.HttpMessageConverter
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Duration

/**
 * 커피챗 홈 요약 API 의 경로·권한·JSON 필드 이름·캐시 헤더·OpenAPI 스펙이 의도와 다르게 바뀌는 것을 막는다.
 * 컨트롤러와 홈 조회 서비스는 실제 구현이고 저장소와 배너 조회만 Fake 다.
 */
@SpringJUnitConfig(CoffeeChatHomeContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatHomeContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatHomeTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.deeper(ME)
        fixture.deeper(OTHER, teamNumber = 3, part = MemberPart.DESIGN)
        fixture.deeper(THIRD, part = null)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `커피챗 홈 요약 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatHomeQueryController::class.java))
            .containsExactly("GET /v1/coffee-chats/me/home hasAuthority('read:member')")
    }

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 아무것도 읽지 않는다`() {
        fixture.confirmed(ME, OTHER, NOW.plus(Duration.ofDays(1)))
        fixture.pending(THIRD, ME)
        fixture.banners.result = listOf(CoffeeChatHomeTestFixture.banner(1))

        expect(get(HOME), 401, "GLOBAL-401-01")
        // 현재 기수 역할이 없으면 read:member 가 없다.
        expect(authenticated(get(HOME), ME, authorities = arrayOf("read:session")), 403, "GLOBAL-403-01")
        expect(authenticated(get(HOME), ME, authorities = emptyArray()), 403, "GLOBAL-403-01")

        assertThat(fixture.myRequests.calls).isEmpty()
        assertThat(fixture.banners.calls).isEmpty()
    }

    @Test
    fun `홈 요약은 카드 유형과 약속과 응답할 신청과 열어두기와 미읽음과 배너를 정해진 필드 이름으로 준다`() {
        // 판정 시각은 한국 시간 12월 29일 12:00 이다.
        val appointment = fixture.confirmed(ME, OTHER, NOW.plus(Duration.ofDays(2)))
        fixture.pending(THIRD, ME)
        fixture.pending(OTHER, ME)
        fixture.unreadNotification(recipientId = ME, occurredAt = NOW.minusSeconds(10))
        fixture.banners.result = listOf(CoffeeChatHomeTestFixture.banner(7))

        val response = ok(authenticated(get(HOME), ME))
        val home = mapper.readTree(response.contentAsByteArray)["data"]

        // 배너의 읽기 URL 이 담겨 있어 응답을 캐시하지 않는다.
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store")
        assertThat(home.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*HOME_FIELDS.toTypedArray())
        assertThat(home["cardType"].asText()).isEqualTo("UPCOMING_APPOINTMENT")
        assertThat(home["upcomingAppointmentCount"].isIntegralNumber).isTrue()
        assertThat(home["upcomingAppointmentCount"].asLong()).isEqualTo(1)
        assertThat(home["respondableRequestCount"].asLong()).isEqualTo(2)
        // 두 건 이상이면 필드는 있고 값이 null 이다.
        assertThat(home.has("respondableRequestId")).isTrue()
        assertThat(home["respondableRequestId"].isNull).isTrue()
        assertThat(home["isOpen"].isBoolean).isTrue()
        assertThat(home["isOpen"].asBoolean()).isTrue()
        assertThat(home["hasUnreadNotification"].isBoolean).isTrue()
        assertThat(home["hasUnreadNotification"].asBoolean()).isTrue()

        val item = home["upcomingAppointments"].single()
        assertThat(item.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*APPOINTMENT_FIELDS.toTypedArray())
        assertThat(item["requestId"].asLong()).isEqualTo(appointment)
        assertThat(item["confirmedStartAt"].asText()).isEqualTo("2026-12-31T03:00:00Z")
        assertThat(item["dDay"].isInt).isTrue()
        assertThat(item["dDay"].asInt()).isEqualTo(2)
        assertThat(item["openChatUrl"].asText()).isEqualTo(OPEN_CHAT_URL)
        assertThat(item["counterpart"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("memberId", "name", "part", "teamNumber")
        assertThat(item["counterpart"]["memberId"].asLong()).isEqualTo(OTHER)
        assertThat(item["counterpart"]["name"].asText()).isEqualTo("디퍼2")
        assertThat(item["counterpart"]["part"].asText()).isEqualTo("DESIGN")
        assertThat(item["counterpart"]["teamNumber"].asInt()).isEqualTo(3)
        assertThat(item["place"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(item["place"]["name"].asText()).isEqualTo(PLACE_NAME)
        assertThat(item["place"]["address"].asText()).isEqualTo(PLACE_ADDRESS)
        assertThat(item["place"]["naverMapUrl"].asText()).isEqualTo(PLACE_MAP_URL)

        val banner = home["banners"].single()
        assertThat(banner.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("bannerId", "imageUrl", "imageUrlExpiresAt", "text", "linkUrl")
        assertThat(banner["bannerId"].asLong()).isEqualTo(7)
        // 신청에 적은 이야기는 홈에 나가지 않는다.
        assertThat(response.contentAsString).doesNotContain(STORY)
    }

    @Test
    fun `응답할 신청이 한 건이면 그 신청 ID 가 숫자로 오고 파트와 팀이 없는 상대는 null 로 온다`() {
        val respondable = fixture.pending(OTHER, ME)
        val home = data(authenticated(get(HOME), ME))

        assertThat(home["cardType"].asText()).isEqualTo("RESPONSE_NEEDED")
        assertThat(home["respondableRequestCount"].asLong()).isEqualTo(1)
        assertThat(home["respondableRequestId"].isIntegralNumber).isTrue()
        assertThat(home["respondableRequestId"].asLong()).isEqualTo(respondable)
        assertThat(home["upcomingAppointments"].isArray).isTrue()
        assertThat(home["upcomingAppointments"]).isEmpty()
        assertThat(home["banners"].isArray).isTrue()
        assertThat(home["banners"]).isEmpty()

        fixture.confirmed(THIRD, ME, NOW.plus(Duration.ofHours(1)))
        val counterpart = data(authenticated(get(HOME), ME))["upcomingAppointments"].single()["counterpart"]

        assertThat(counterpart.has("part")).isTrue()
        assertThat(counterpart["part"].isNull).isTrue()
        assertThat(counterpart.has("teamNumber")).isTrue()
        assertThat(counterpart["teamNumber"].isNull).isTrue()
    }

    @Test
    fun `카드 유형은 네 가지 값으로 나간다`() {
        val closed = 11L
        fixture.deeper(closed, open = false)

        assertThat(data(authenticated(get(HOME), ME))["cardType"].asText()).isEqualTo("REQUEST_GUIDE")
        assertThat(data(authenticated(get(HOME), closed))["cardType"].asText()).isEqualTo("OPEN_GUIDE")
        assertThat(data(authenticated(get(HOME), closed))["isOpen"].asBoolean()).isFalse()
        fixture.pending(OTHER, closed)
        assertThat(data(authenticated(get(HOME), closed))["cardType"].asText()).isEqualTo("RESPONSE_NEEDED")
        fixture.confirmed(closed, THIRD, NOW.plus(Duration.ofDays(1)))
        assertThat(data(authenticated(get(HOME), closed))["cardType"].asText()).isEqualTo("UPCOMING_APPOINTMENT")
    }

    @Test
    fun `OpenAPI 스펙에 커피챗 홈 요약의 응답과 오류 스키마가 드러난다`() {
        val docs = mapper.readTree(mvc.perform(get("/v3/api-docs")).andReturn().response.contentAsByteArray)
        val schemas = docs["components"]["schemas"]
        val operation = docs["paths"][HOME]["get"]

        assertThat(docs["paths"][HOME].fieldNames().asSequence().toList()).containsExactly("get")
        assertThat(operation["tags"].map { it.asText() }).containsExactly("Coffee Chat Home Query")
        // 로그인한 회원 ID 와 서블릿 응답은 파라미터로 드러나지 않는다. 400 과 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(operation.has("parameters")).isFalse()
        assertThat(operation["responses"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500")
        assertThat(ref(operation, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatHomeResponse")
        listOf("401", "403", "404").forEach { status ->
            assertThat(ref(operation, status)).describedAs(status).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        assertThat(operation["responses"]["401"]["description"].asText()).contains("GLOBAL-401-01", "JWT-401-1")
        assertThat(operation["responses"]["403"]["description"].asText()).contains("GLOBAL-403-01")
        assertThat(operation["responses"]["404"]["description"].asText()).contains("COHORT-404-1")
        // 카드 우선순위와 경계를 설명에 적는다.
        assertThat(operation["description"].asText())
            .contains("UPCOMING_APPOINTMENT", "RESPONSE_NEEDED", "OPEN_GUIDE", "REQUEST_GUIDE", "최대 5건", "한국 시간", "탈퇴")

        val home = schemas["CoffeeChatHomeResponse"]["properties"]
        assertThat(home.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*HOME_FIELDS.toTypedArray())
        assertThat(home["cardType"]["enum"].map { it.asText() })
            .containsExactly("UPCOMING_APPOINTMENT", "RESPONSE_NEEDED", "OPEN_GUIDE", "REQUEST_GUIDE")
        assertThat(home["upcomingAppointmentCount"]["type"].asText()).isEqualTo("integer")
        assertThat(home["upcomingAppointmentCount"]["format"].asText()).isEqualTo("int64")
        assertThat(home["upcomingAppointments"]["type"].asText()).isEqualTo("array")
        assertThat(home["upcomingAppointments"]["items"]["\$ref"].asText())
            .isEqualTo("#/components/schemas/CoffeeChatHomeAppointmentResponse")
        assertThat(home["respondableRequestCount"]["format"].asText()).isEqualTo("int64")
        assertThat(home["respondableRequestId"]["nullable"].asBoolean()).isTrue()
        assertThat(home["isOpen"]["type"].asText()).isEqualTo("boolean")
        assertThat(home["isOpen"].path("description").asText()).isNotBlank()
        assertThat(home["hasUnreadNotification"]["type"].asText()).isEqualTo("boolean")
        assertThat(home["banners"]["items"]["\$ref"].asText()).isEqualTo("#/components/schemas/CoffeeChatBannerResponse")

        val appointment = schemas["CoffeeChatHomeAppointmentResponse"]["properties"]
        assertThat(appointment.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*APPOINTMENT_FIELDS.toTypedArray())
        assertThat(appointment["confirmedStartAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(appointment["dDay"]["type"].asText()).isEqualTo("integer")
        assertThat(appointment["dDay"]["format"].asText()).isEqualTo("int32")
        assertThat(appointment["counterpart"]["\$ref"].asText()).isEqualTo("#/components/schemas/CoffeeChatHomeCounterpartResponse")
        assertThat(appointment["place"]["\$ref"].asText()).isEqualTo("#/components/schemas/CoffeeChatRequestPlaceResponse")

        val counterpart = schemas["CoffeeChatHomeCounterpartResponse"]["properties"]
        assertThat(counterpart.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("memberId", "name", "part", "teamNumber")
        assertThat(counterpart["part"]["nullable"].asBoolean()).isTrue()
        assertThat(counterpart["part"]["enum"].map { it.asText() }).containsExactly(*MemberPart.entries.map { it.name }.toTypedArray())
        assertThat(counterpart["teamNumber"]["nullable"].asBoolean()).isTrue()

        // 요구에 없는 값(진행 중·만남 완료·취소·후기·다른 시간 제안, 거절 사유, 이야기)은 홈 스키마에 없다.
        listOf("CoffeeChatHomeResponse", "CoffeeChatHomeAppointmentResponse", "CoffeeChatHomeCounterpartResponse").forEach { name ->
            assertThat(schemas[name]["properties"].fieldNames().asSequence().toList())
                .describedAs(name)
                .doesNotContain("status", "inProgress", "met", "canceled", "review", "reviewStatus", "rejectReason", "story", "direction")
        }
    }

    private fun expect(
        request: MockHttpServletRequestBuilder,
        expectedStatus: Int,
        code: String,
    ) {
        val response = mvc.perform(request).andReturn().response
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(expectedStatus)
        assertThat(mapper.readTree(response.contentAsByteArray).path("code").asText())
            .describedAs(response.contentAsString)
            .isEqualTo(code)
    }

    private fun ok(request: MockHttpServletRequestBuilder): MockHttpServletResponse {
        val response = mvc.perform(request).andReturn().response
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        return response
    }

    private fun data(request: MockHttpServletRequestBuilder): JsonNode = mapper.readTree(ok(request).contentAsByteArray)["data"]

    private fun ref(
        operation: JsonNode,
        status: String,
    ): String = operation["responses"][status]["content"]["application/json"]["schema"]["\$ref"].asText()

    private fun endpoints(vararg controllers: Class<*>): Set<String> =
        controllers
            .flatMap { controller ->
                controller.declaredMethods
                    .filterNot { it.isSynthetic || it.isBridge }
                    .mapNotNull { method ->
                        val mapping =
                            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                                ?: return@mapNotNull null
                        val authority =
                            AnnotatedElementUtils
                                .findMergedAnnotation(method, PreAuthorize::class.java)
                                ?.value
                                ?: "permitAll"
                        "${mapping.method.single()} ${mapping.path.firstOrNull().orEmpty()} $authority"
                    }
            }.toSet()

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        actorMemberId: Long,
        authorities: Array<String> = arrayOf("read:member"),
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(
                    actorMemberId.toString(),
                    null,
                    authorities.map(::SimpleGrantedAuthority),
                ),
            ),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(
        // 컨트롤러가 돌려준 CustomResponse 의 상태를 HTTP 상태로 옮긴다.
        CustomResponseStatusAspect::class,
        CoffeeChatHomeQueryController::class,
        GlobalExceptionHandler::class,
        SwaggerConfig::class,
        SwaggerConvertersConfig::class,
        OperationIdCustomizer::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
        // 운영에서는 자동 설정으로 켜진다. SpringDocConfiguration 이 먼저 등록돼 있어야 조건을 통과하므로 그 뒤에 둔다.
        SpringDocJacksonKotlinModuleConfiguration::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config : WebMvcConfigurer {
        @Autowired lateinit var objectMapper: ObjectMapper

        // 운영과 같은 Spring Boot ObjectMapper 로 응답을 직렬화해 시각이 ISO-8601 문자열로 나가는지 확인한다.
        override fun extendMessageConverters(converters: MutableList<HttpMessageConverter<*>>) {
            converters.filterIsInstance<MappingJackson2HttpMessageConverter>().forEach { it.objectMapper = objectMapper }
        }

        @Bean fun fixture(): CoffeeChatHomeTestFixture = CoffeeChatHomeTestFixture()

        @Bean
        fun coffeeChatHomeQueryService(fixture: CoffeeChatHomeTestFixture): CoffeeChatHomeQueryService = fixture.service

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
        const val HOME = "/v1/coffee-chats/me/home"
        const val ME = 1L
        const val OTHER = 2L
        const val THIRD = 3L

        val HOME_FIELDS =
            listOf(
                "cardType",
                "upcomingAppointmentCount",
                "upcomingAppointments",
                "respondableRequestCount",
                "respondableRequestId",
                "isOpen",
                "hasUnreadNotification",
                "banners",
            )
        val APPOINTMENT_FIELDS = listOf("requestId", "confirmedStartAt", "dDay", "counterpart", "place", "openChatUrl")
    }
}
