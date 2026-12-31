package core.application.notification.inbox.presentation.controller

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.application.service.InboxNotificationReadService
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.FakeInboxNotificationActionResolver
import core.application.support.FakeInboxNotificationPersistencePort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.auth.vo.SubjectType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springdoc.core.configuration.SpringDocConfiguration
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
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.core.userdetails.User
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Instant

/**
 * 알림함 API 의 경로·권한·요청 검증·응답 필드와 OpenAPI 스펙을 고정한다.
 * 컨트롤러와 서비스는 실제 구현을 쓰고 저장소만 인메모리로 바꾼다.
 */
@SpringJUnitConfig(InboxNotificationContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class InboxNotificationContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var port: FakeInboxNotificationPersistencePort

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        port.clear()
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `알림함 API 경로와 권한은 고정이다`() {
        assertThat(
            endpoints(
                InboxNotificationQueryController::class.java,
                InboxNotificationCommandController::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "GET /v1/notifications/inbox isAuthenticated()",
            "GET /v1/notifications/inbox/unread isAuthenticated()",
            "PATCH /v1/notifications/inbox/{notificationId}/read isAuthenticated()",
        )
    }

    @Test
    fun `익명은 알림함 API 에 접근할 수 없다`() {
        listOf(
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT"),
            get("/v1/notifications/inbox/unread"),
            patch("/v1/notifications/inbox/1/read"),
        ).forEach { request ->
            assertThat(mvc.perform(request).andReturn().response.status).isIn(401, 403)
        }
    }

    @Test
    fun `롤링페이퍼 외부인 토큰은 같은 ID 의 회원 알림함에 접근할 수 없고 403 을 받는다`() {
        // 외부인 ID 와 숫자가 같은 회원의 알림이 있어도 회원으로 해석되지 않는다.
        record(recipient = EXTERNAL_MEMBER_ID, dedupKey = "k1")

        listOf(
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT"),
            get("/v1/notifications/inbox/unread"),
            patch("/v1/notifications/inbox/1/read"),
        ).forEach { request ->
            mvc.perform(externalAuthenticated(request))
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("JWT-403-1"))
                .andExpect(jsonPath("$.data").doesNotExist())
        }
        assertThat(port.all().single().readAt).isNull()
    }

    @Test
    fun `권한이 하나도 없는 로그인 회원도 본인 알림함을 조회한다`() {
        record(recipient = 1, dedupKey = "coffee-chat:request:31:received", targetId = 31, payload = mapOf("round" to "1"))
        record(recipient = 2, dedupKey = "coffee-chat:request:99:received", targetId = 99)

        mvc.perform(authenticated(get("/v1/notifications/inbox").param("area", "COFFEE_CHAT")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data.notifications.length()").value(1))
            .andExpect(jsonPath("$.data.notifications[0].notificationId").value(1))
            .andExpect(jsonPath("$.data.notifications[0].area").value("COFFEE_CHAT"))
            .andExpect(jsonPath("$.data.notifications[0].type").value("COFFEE_CHAT_REQUEST_RECEIVED"))
            .andExpect(jsonPath("$.data.notifications[0].category").value("RECEIVED"))
            .andExpect(jsonPath("$.data.notifications[0].targetType").value("COFFEE_CHAT_REQUEST"))
            .andExpect(jsonPath("$.data.notifications[0].targetId").value(31))
            .andExpect(jsonPath("$.data.notifications[0].title").value("커피챗 신청이 도착했어요"))
            .andExpect(jsonPath("$.data.notifications[0].body").value("신청 내용을 확인해 주세요"))
            .andExpect(jsonPath("$.data.notifications[0].payload.round").value("1"))
            .andExpect(jsonPath("$.data.notifications[0].occurredAt").value("2026-12-29T03:00:00Z"))
            .andExpect(jsonPath("$.data.notifications[0].isRead").value(false))
            .andExpect(jsonPath("$.data.notifications[0].readAt").doesNotExist())
            .andExpect(jsonPath("$.data.notifications[0].availableActions[0]").value("ACCEPT"))
            .andExpect(jsonPath("$.data.notifications[0].targetStatus").value("PENDING"))
            .andExpect(jsonPath("$.data.notifications[0].dedupKey").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.notifications[0].pushRequested").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.notifications[0].recipientId").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.data.hasNext").value(false))
            .andExpect(jsonPath("$.data.nextCursor").doesNotExist())
    }

    @Test
    fun `필터와 커서와 크기를 쿼리 파라미터로 받아 다음 페이지를 이어서 조회한다`() {
        (1..3).forEach { index ->
            record(recipient = 1, dedupKey = "k$index", targetId = index.toLong(), occurredAt = NOW.minusSeconds(index.toLong()))
        }

        val first =
            mvc.perform(
                authenticated(get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("filter", "RECEIVED").param("size", "2")),
            )
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.notifications.length()").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andReturn()
        val nextCursor = mapper.readTree(first.response.contentAsString)["data"]["nextCursor"].asText()

        mvc.perform(
            authenticated(get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("cursor", nextCursor).param("size", "2")),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notifications.length()").value(1))
            .andExpect(jsonPath("$.data.notifications[0].notificationId").value(3))
            .andExpect(jsonPath("$.data.hasNext").value(false))
        mvc.perform(authenticated(get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("filter", "SENT")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notifications.length()").value(0))
    }

    @Test
    fun `잘못된 조회 조건은 누락·타입·범위·커서를 가리지 않고 같은 코드의 400 으로 거절한다`() {
        listOf(
            get("/v1/notifications/inbox"),
            get("/v1/notifications/inbox").param("area", "UNKNOWN"),
            get("/v1/notifications/inbox").param("area", "coffee_chat"),
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("filter", "UNKNOWN"),
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("size", "many"),
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("size", "0"),
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("size", "51"),
            get("/v1/notifications/inbox").param("area", "COFFEE_CHAT").param("cursor", "not-a-cursor"),
        ).forEach { request ->
            mvc.perform(authenticated(request))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.status").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.code").value("NOTIFICATION-400-02"))
        }
    }

    @Test
    fun `미읽음 여부를 전체와 탭별로 내려준다`() {
        record(recipient = 1, dedupKey = "gathering:invited:7", type = TestInboxNotificationType.GATHERING_INVITED, targetType = "GATHERING")

        mvc.perform(authenticated(get("/v1/notifications/inbox/unread")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.hasUnread").value(true))
            .andExpect(jsonPath("$.data.areas.length()").value(2))
            .andExpect(jsonPath("$.data.areas[0].area").value("COFFEE_CHAT"))
            .andExpect(jsonPath("$.data.areas[0].hasUnread").value(false))
            .andExpect(jsonPath("$.data.areas[1].area").value("GATHERING"))
            .andExpect(jsonPath("$.data.areas[1].hasUnread").value(true))
        mvc.perform(authenticated(get("/v1/notifications/inbox/unread"), memberId = 2))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.hasUnread").value(false))
    }

    @Test
    fun `본인 알림 읽음 처리는 여러 번 요청해도 성공하고 목록과 미읽음에 반영된다`() {
        record(recipient = 1, dedupKey = "k1")

        // 운영과 같이 응답 상태를 CustomResponse 의 상태로 맞추는 Aspect 를 거쳐 HTTP 204 가 된다.
        // 204 응답에서 본문이 실제로 비는지는 InboxNotificationReadHttpResponseTest 가 내장 서버로 확인한다.
        repeat(2) {
            mvc.perform(authenticated(patch("/v1/notifications/inbox/1/read")))
                .andExpect(status().isNoContent)
                .andExpect(jsonPath("$.code").value("GLOBAL-204-01"))
                .andExpect(jsonPath("$.data").doesNotExist())
        }

        mvc.perform(authenticated(get("/v1/notifications/inbox").param("area", "COFFEE_CHAT")))
            .andExpect(jsonPath("$.data.notifications[0].isRead").value(true))
            .andExpect(jsonPath("$.data.notifications[0].readAt").value("2026-12-29T03:00:00Z"))
        mvc.perform(authenticated(get("/v1/notifications/inbox/unread")))
            .andExpect(jsonPath("$.data.hasUnread").value(false))
    }

    @Test
    fun `다른 회원의 알림과 없는 알림은 구분할 수 없는 같은 404 로 응답한다`() {
        record(recipient = 2, dedupKey = "k1")

        val others =
            mvc.perform(authenticated(patch("/v1/notifications/inbox/1/read")))
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("NOTIFICATION-404-02"))
                .andReturn().response.contentAsString
        val missing =
            mvc.perform(authenticated(patch("/v1/notifications/inbox/999/read")))
                .andExpect(status().isNotFound)
                .andReturn().response.contentAsString

        assertThat(others).isEqualTo(missing)
        assertThat(port.all().single().readAt).isNull()
        mvc.perform(authenticated(patch("/v1/notifications/inbox/wrong/read")))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
    }

    @Test
    fun `OpenAPI 스펙에 알림함 경로와 파라미터·응답 스키마가 타입과 함께 들어간다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val paths = document["paths"]
        val list = paths["/v1/notifications/inbox"]["get"]
        val parameters = list["parameters"].associateBy { it["name"].asText() }

        assertThat(parameters.keys).containsExactlyInAnyOrder("area", "filter", "cursor", "size")
        assertThat(parameters.getValue("area")["required"].asBoolean()).isTrue()
        assertThat(parameters.getValue("area")["schema"]["enum"].map { it.asText() }).containsExactly("COFFEE_CHAT", "GATHERING")
        assertThat(parameters.getValue("filter")["required"].asBoolean()).isFalse()
        assertThat(parameters.getValue("filter")["schema"]["enum"].map { it.asText() })
            .containsExactly("ALL", "RECEIVED", "SENT", "REMINDER")
        assertThat(parameters.getValue("size")["schema"]["type"].asText()).isEqualTo("integer")
        assertThat(paths["/v1/notifications/inbox/unread"]["get"].path("parameters").isMissingNode).isTrue()
        val read = paths["/v1/notifications/inbox/{notificationId}/read"]["patch"]
        assertThat(read["parameters"].map { it["name"].asText() }).containsExactly("notificationId")
        assertThat(read["responses"].fieldNames().asSequence().toList()).contains("204", "400", "401", "403", "404")
        assertThat(read["responses"]["204"].path("content").isMissingNode).`as`("204 응답에는 본문 스키마가 없다").isTrue()
        assertThat(list["responses"].fieldNames().asSequence().toList()).contains("200", "400", "401", "403")
        assertThat(paths["/v1/notifications/inbox/unread"]["get"]["responses"].fieldNames().asSequence().toList())
            .contains("200", "401", "403")
        listOf(list, paths["/v1/notifications/inbox/unread"]["get"], read).forEach { operation ->
            assertThat(operation["responses"]["403"]["description"].asText()).contains("JWT-403-1")
        }
        assertThat(list["responses"]["400"]["description"].asText()).contains("NOTIFICATION-400-02")

        val schemas = document["components"]["schemas"]
        val item = schemas["InboxNotificationResponse"]["properties"]
        assertThat(item.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(
            "notificationId", "area", "type", "category", "targetType", "targetId", "title", "body", "payload",
            "occurredAt", "isRead", "readAt", "availableActions", "targetStatus",
        )
        assertThat(item["availableActions"]["items"]["type"].asText()).isEqualTo("string")
        assertThat(item["payload"]["additionalProperties"]["type"].asText()).isEqualTo("string")
        assertThat(item["readAt"]["nullable"].asBoolean()).isTrue()
        assertThat(schemas["InboxNotificationsResponse"]["properties"]["nextCursor"]["nullable"].asBoolean()).isTrue()
        listOf("CustomResponseInboxNotificationsResponse", "CustomResponseInboxNotificationUnreadResponse").forEach { name ->
            assertThat(schemas[name]["properties"]["status"]["type"].asText()).`as`(name).isEqualTo("string")
            assertThat(schemas[name]["required"].map { it.asText() }).`as`(name).contains("data")
        }

        val mangling = Regex("-[A-Za-z0-9_]+$")
        paths.fields().forEach { (path, methods) ->
            methods.fields().forEach { (method, operation) ->
                assertThat(mangling.containsMatchIn(operation["operationId"].asText())).`as`("$method $path operationId").isFalse()
                operation["responses"].fields().forEach { (status, response) ->
                    response.path("content").fields().forEach { (mediaType, content) ->
                        assertThat(content.path("schema").isEmpty).`as`("$method $path $status $mediaType schema").isFalse()
                    }
                }
            }
        }
    }

    private fun record(
        recipient: Long,
        dedupKey: String,
        targetId: Long = 1L,
        targetType: String = "COFFEE_CHAT_REQUEST",
        type: TestInboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
        occurredAt: Instant = NOW,
        payload: Map<String, String> = emptyMap(),
    ) = port.insertIfAbsent(
        listOf(MemberId(recipient)),
        draft(type = type, targetId = targetId, targetType = targetType, occurredAt = occurredAt, dedupKey = dedupKey, payload = payload),
        NOW,
    )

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

    /** 권한(authority) 없이 로그인만 한 회원. 지난 기수 회원처럼 권한 목록이 비어 있는 경우를 나타낸다. */
    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        memberId: Long = 1,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(UsernamePasswordAuthenticationToken(memberId.toString(), null, emptyList())),
        )

    /** 운영 필터가 롤링페이퍼 외부인 토큰으로 만드는 인증과 같은 모양(주체는 외부인 ID, credentials 는 토큰)이다. */
    private fun externalAuthenticated(request: MockHttpServletRequestBuilder): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(User(EXTERNAL_MEMBER_ID.toString(), "", emptyList()), EXTERNAL_TOKEN, emptyList()),
            ),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(
        CustomResponseStatusAspect::class,
        InboxNotificationQueryController::class,
        InboxNotificationCommandController::class,
        InboxNotificationQueryService::class,
        InboxNotificationReadService::class,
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
        @Autowired lateinit var objectMapper: ObjectMapper

        // 운영과 같은 Spring Boot ObjectMapper 로 응답을 직렬화해 시각이 ISO-8601 문자열로 나가는지 확인한다.
        override fun extendMessageConverters(converters: MutableList<HttpMessageConverter<*>>) {
            converters.filterIsInstance<MappingJackson2HttpMessageConverter>().forEach { it.objectMapper = objectMapper }
        }

        @Bean fun port(): FakeInboxNotificationPersistencePort = FakeInboxNotificationPersistencePort()

        @Bean fun clock(): MutableClock = MutableClock(NOW)

        @Bean
        fun coffeeChatActionResolver(): InboxNotificationActionResolver =
            FakeInboxNotificationActionResolver(
                area = InboxNotificationArea.COFFEE_CHAT,
                states =
                    mapOf(
                        InboxNotificationTarget("COFFEE_CHAT_REQUEST", 31) to
                            InboxNotificationTargetState(availableActions = listOf("ACCEPT", "REJECT"), status = "PENDING"),
                    ),
            )

        // 운영과 같이 토큰의 주체 종류를 확인하는 resolver. 외부인 토큰만 외부인으로 답한다.
        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            val tokens = mock(JwtTokenProvider::class.java)
            `when`(tokens.getSubjectType(EXTERNAL_TOKEN)).thenReturn(SubjectType.EXTERNAL_MEMBER)
            resolvers.add(CurrentMemberIdArgumentResolver(tokens))
        }

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http.csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private companion object {
        const val EXTERNAL_TOKEN = "external-member-token"
        const val EXTERNAL_MEMBER_ID = 7L
        val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
    }
}
