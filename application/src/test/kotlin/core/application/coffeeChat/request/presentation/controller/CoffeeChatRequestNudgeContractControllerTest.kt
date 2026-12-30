package core.application.coffeeChat.request.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Duration

/**
 * 콕 찌르기 API 의 경로·권한·JSON 필드 이름·오류 코드·OpenAPI 스펙이 의도와 다르게 바뀌는 것을 막는다.
 * 컨트롤러와 서비스, 알림 기록은 실제 구현이고 저장소만 Fake 다.
 */
@SpringJUnitConfig(CoffeeChatRequestNudgeContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatRequestNudgeContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatRequestTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.deeper(REQUESTER)
        fixture.deeper(RECEIVER, part = MemberPart.DESIGN)
        fixture.deeper(STRANGER)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `콕 찌르기 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatRequestNudgeCommandController::class.java))
            .containsExactly("POST /v1/coffee-chats/requests/{requestId}/nudge hasAuthority('read:member')")
    }

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 아무것도 기록되지 않는다`() {
        val id = nudgeable()

        expect(post("$REQUESTS/$id/nudge"), 401, "GLOBAL-401-01")
        // 현재 기수 역할이 없으면 read:member 가 없다.
        expect(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER, authorities = arrayOf("read:session")), 403, "GLOBAL-403-01")
        expect(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER, authorities = emptyArray()), 403, "GLOBAL-403-01")

        assertNothingRecorded()
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `신청한 회원이 찌르면 200 이고 약속된 필드만 내려가며 행동 목록에서 콕 찌르기가 빠진다`() {
        val id = nudgeable()
        val before = data(authenticated(get("$REQUESTS/$id"), REQUESTER), 200)
        assertThat(before["availableActions"].map { it.asText() }).containsExactly("WITHDRAW", "NUDGE")

        val state = data(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER), 200)

        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["requestId"].asLong()).isEqualTo(id)
        assertThat(state["status"].asText()).isEqualTo("PENDING")
        assertThat(state["statusChangedAt"].asText()).isEqualTo(NOW.toString())
        assertThat(state["confirmedStartAt"].isNull).isTrue()
        assertThat(state["availableActions"].map { it.asText() }).containsExactly("WITHDRAW")
        val after = data(authenticated(get("$REQUESTS/$id"), REQUESTER), 200)
        assertThat(after["availableActions"].map { it.asText() }).containsExactly("WITHDRAW")
        // 받은 회원의 알림함에 한 건, 푸시는 없다.
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId.value).isEqualTo(RECEIVER)
        assertThat(notification.type).isEqualTo("REQUEST_NUDGED")
        assertThat(notification.pushRequested).isFalse()
        assertThat(fixture.pushCalls).isEmpty()
    }

    @Test
    fun `다시 찌르면 409-14 이고 알림은 늘지 않는다`() {
        val id = nudgeable()
        data(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER), 200)

        expect(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-14")

        assertThat(fixture.inbox.all()).hasSize(1)
        assertThat(fixture.reminders.all()).hasSize(1)
    }

    @Test
    fun `신청 후 48시간이 되기 전이면 409-13 이다`() {
        val id = fixture.existingRequest(REQUESTER, RECEIVER, requestedAt = NOW).requireId().value
        fixture.clock.now = NOW.plus(Duration.ofHours(48)).minusSeconds(1)

        expect(authenticated(post("$REQUESTS/$id/nudge"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-13")

        assertNothingRecorded()
    }

    @Test
    fun `받은 회원이 찌르면 403-03 이고 당사자가 아닌 회원과 없는 신청은 같은 404 응답이다`() {
        val id = nudgeable()

        expect(authenticated(post("$REQUESTS/$id/nudge"), RECEIVER), 403, "COFFEE_CHAT_REQUEST-403-03")
        val asStranger = mvc.perform(authenticated(post("$REQUESTS/$id/nudge"), STRANGER)).andReturn().response
        val notExists = mvc.perform(authenticated(post("$REQUESTS/999/nudge"), REQUESTER)).andReturn().response

        assertThat(asStranger.status).isEqualTo(404)
        assertThat(mapper.readTree(asStranger.contentAsByteArray)["code"].asText()).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        // 신청이 있는지 드러나지 않게 응답 본문이 완전히 같다.
        assertThat(asStranger.contentAsString).isEqualTo(notExists.contentAsString)
        assertNothingRecorded()
    }

    @Test
    fun `응답 기한이 지났으면 409-07 이고 이미 처리된 신청이면 409-08 이다`() {
        val overdue = fixture.existingRequest(REQUESTER, RECEIVER, requestedAt = NOW).requireId().value
        val rejected =
            fixture.existingRequest(REQUESTER, RECEIVER, status = CoffeeChatRequestStatus.REJECTED, requestedAt = NOW).requireId().value
        val expired =
            fixture.existingRequest(REQUESTER, RECEIVER, status = CoffeeChatRequestStatus.EXPIRED, requestedAt = NOW).requireId().value
        fixture.clock.now = NOW.plus(CoffeeChatRequest.RESPONSE_PERIOD)

        expect(authenticated(post("$REQUESTS/$overdue/nudge"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-07")
        expect(authenticated(post("$REQUESTS/$rejected/nudge"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-08")
        expect(authenticated(post("$REQUESTS/$expired/nudge"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-07")

        assertNothingRecorded()
    }

    @Test
    fun `신청 ID 가 숫자가 아니면 400 이다`() {
        expect(authenticated(post("$REQUESTS/abc/nudge"), REQUESTER), 400, "GLOBAL-400-01")
    }

    @Test
    fun `OpenAPI 스펙에 경로와 응답 필드와 오류 응답이 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect { assertThat(it.response.status).isEqualTo(200) }.andReturn().response.contentAsString)
        val paths = document["paths"]
        val schemas = document["components"]["schemas"]

        assertThat(paths.fieldNames().asSequence().toList()).contains("$DETAIL/nudge")
        assertThat(paths["$DETAIL/nudge"].fieldNames().asSequence().toList()).containsExactly("post")
        val operation = paths["$DETAIL/nudge"]["post"]
        assertThat(operation["operationId"].asText()).doesNotContainPattern("-[A-Za-z0-9_]+$")
        // 로그인한 회원 ID 는 파라미터로 드러나지 않고 경로의 신청 ID 만 있다.
        assertThat(operation["parameters"].map { it["name"].asText() }).containsExactly("requestId")
        val requestId = operation["parameters"].single()
        assertThat(requestId["in"].asText()).isEqualTo("path")
        assertThat(requestId["required"].asBoolean()).isTrue()
        assertThat(requestId["schema"]["type"].asText()).isEqualTo("integer")
        assertThat(requestId["schema"]["format"].asText()).isEqualTo("int64")
        assertThat(operation.path("requestBody").isMissingNode).isTrue()
        // 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(responseCodes(operation)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "500")
        assertThat(ref(operation, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatRequestStateResponse")
        listOf("400", "401", "403", "404", "409").forEach { status ->
            assertThat(ref(operation, status)).describedAs(status).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        listOf("403" to "COFFEE_CHAT_REQUEST-403-03", "409" to "COFFEE_CHAT_REQUEST-409-13", "409" to "COFFEE_CHAT_REQUEST-409-14").forEach { (status, code) ->
            assertThat(operation["responses"][status]["description"].asText()).contains(code)
        }
        val state = schemas["CoffeeChatRequestStateResponse"]["properties"]
        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["availableActions"]["items"]["enum"].map { it.asText() }).containsExactly("ACCEPT", "REJECT", "WITHDRAW", "NUDGE")
        assertThat(schemas["CoffeeChatRequestDetailResponse"]["properties"]["availableActions"]["items"]["enum"].map { it.asText() })
            .containsExactly("ACCEPT", "REJECT", "WITHDRAW", "NUDGE")
    }

    /** 신청한 지 정확히 48시간이 된 대기 신청. */
    private fun nudgeable(): Long {
        val id = fixture.existingRequest(REQUESTER, RECEIVER, requestedAt = NOW).requireId().value
        fixture.clock.now = NOW.plus(Duration.ofHours(48))
        return id
    }

    private fun assertNothingRecorded() {
        assertThat(fixture.reminders.all()).isEmpty()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
    }

    private fun expect(
        request: MockHttpServletRequestBuilder,
        expectedStatus: Int,
        code: String,
        label: String = "",
    ) {
        val response = mvc.perform(request).andReturn().response
        assertThat(response.status).describedAs("$label ${response.contentAsString}").isEqualTo(expectedStatus)
        assertThat(mapper.readTree(response.contentAsByteArray).path("code").asText())
            .describedAs("$label ${response.contentAsString}")
            .isEqualTo(code)
    }

    private fun data(
        request: MockHttpServletRequestBuilder,
        expectedStatus: Int,
    ): JsonNode {
        val response = mvc.perform(request).andReturn().response
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(expectedStatus)
        return mapper.readTree(response.contentAsByteArray)["data"]
    }

    private fun ref(
        operation: JsonNode,
        status: String,
    ): String = operation["responses"][status]["content"]["application/json"]["schema"]["\$ref"].asText()

    private fun responseCodes(operation: JsonNode): List<String> = operation["responses"].fieldNames().asSequence().toList()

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
        // 컨트롤러가 돌려준 CustomResponse 의 상태(200, 204)를 HTTP 상태로 옮긴다.
        CustomResponseStatusAspect::class,
        CoffeeChatRequestQueryController::class,
        CoffeeChatRequestNudgeCommandController::class,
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

        @Bean fun fixture(): CoffeeChatRequestTestFixture = CoffeeChatRequestTestFixture()

        @Bean
        fun coffeeChatRequestQueryService(fixture: CoffeeChatRequestTestFixture): CoffeeChatRequestQueryService = fixture.queryService

        @Bean
        fun coffeeChatRequestNudgeService(fixture: CoffeeChatRequestTestFixture): CoffeeChatRequestNudgeService = fixture.nudgeService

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
        const val REQUESTS = "/v1/coffee-chats/requests"
        const val DETAIL = "/v1/coffee-chats/requests/{requestId}"
        const val REQUESTER = 1L
        const val RECEIVER = 2L
        const val STRANGER = 3L
        val STATE_FIELDS = listOf("requestId", "status", "statusChangedAt", "confirmedStartAt", "availableActions")
    }
}
