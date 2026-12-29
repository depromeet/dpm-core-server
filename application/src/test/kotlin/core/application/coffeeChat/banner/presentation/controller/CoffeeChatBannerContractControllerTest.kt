package core.application.coffeeChat.banner.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.banner.FakeCoffeeChatBannerPersistencePort
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.image.FakeImagePersistencePort
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.MutableClock
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.image.aggregate.Image
import core.domain.image.enums.ImageContentType
import core.domain.image.vo.ImageId
import core.domain.member.aggregate.Member
import core.domain.member.aggregate.MemberCohort
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberCohortId
import core.domain.member.vo.MemberId
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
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
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.MediaType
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
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 배너 API 의 경로·권한·요청 검증·응답 형식과 OpenAPI 스펙을 실제 서비스와 Fake 포트로 확인한다.
 * 권한 문자열은 JWT 에 담기는 현재 기수 권한을 흉내 낸다(디퍼: read:member, 운영진: update:member 포함).
 */
@SpringJUnitConfig(CoffeeChatBannerContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class CoffeeChatBannerContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var banners: FakeCoffeeChatBannerPersistencePort

    @Autowired lateinit var images: FakeImagePersistencePort

    @Autowired lateinit var storage: FakeImageStoragePort

    @Autowired lateinit var members: MemberQueryUseCase

    @Autowired lateinit var cohorts: CohortQueryUseCase

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        reset(members, cohorts)
        `when`(cohorts.findActiveCohortId()).thenReturn(ACTIVE_COHORT)
        stubMember(ORGANIZER, ACTIVE_COHORT)
        stubMember(DEEPER, ACTIVE_COHORT)
        banners.clear()
        images.images.clear()
        storage.calls.clear()
        images.images[IMAGE_ID] = Image(IMAGE_ID, MemberId(ORGANIZER), "images/banner", ImageContentType.PNG, 10L, NOW)
        mvc =
            MockMvcBuilders
                .webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `배너 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatBannerQueryController::class.java, CoffeeChatBannerCommandController::class.java))
            .containsExactlyInAnyOrder(
                "GET /v1/coffee-chats/banners isAuthenticated()",
                "GET /v1/coffee-chats/banners/management hasAuthority('update:member')",
                "POST /v1/coffee-chats/banners hasAuthority('update:member')",
                "PUT /v1/coffee-chats/banners/{bannerId} hasAuthority('update:member')",
            )
    }

    @Test
    fun `운영진이 등록한 배너는 관리 목록과 회원 홈 조회에 나온다`() {
        val created =
            mvc.perform(organizer(json(post(BANNERS), body())))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.code").value("GLOBAL-201-01"))
                .andExpect(jsonPath("$.data.cohortId").value(ACTIVE_COHORT.value))
                .andExpect(jsonPath("$.data.imageId").value(IMAGE_ID.value))
                .andExpect(jsonPath("$.data.startAt").value("2026-12-29T00:00:00"))
                .andExpect(jsonPath("$.data.endAt").value("2027-01-05T00:00:00"))
                .andExpect(jsonPath("$.data.displayOrder").value(0))
                .andReturn()
        val bannerId = mapper.readTree(created.response.contentAsString)["data"]["bannerId"].asLong()

        mvc.perform(organizer(get(MANAGEMENT)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.banners.length()").value(1))
            .andExpect(jsonPath("$.data.banners[0].bannerId").value(bannerId))
            .andExpect(jsonPath("$.data.banners[0].imageUrl").doesNotExist())

        mvc.perform(deeper(get(BANNERS)))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.banners.length()").value(1))
            .andExpect(jsonPath("$.data.banners[0].bannerId").value(bannerId))
            .andExpect(jsonPath("$.data.banners[0].text").value("커피챗 후기 남기고 선물 받기"))
            .andExpect(jsonPath("$.data.banners[0].linkUrl").value("https://example.com/events/coffee-chat"))
            .andExpect(jsonPath("$.data.banners[0].imageUrl").isNotEmpty)
            .andExpect(jsonPath("$.data.banners[0].imageUrlExpiresAt").value("2026-12-29T04:01:00Z"))
            .andExpect(jsonPath("$.data.banners[0].imageId").doesNotExist())
    }

    @Test
    fun `노출 중인 배너가 없으면 회원 홈 조회는 빈 배열이다`() {
        mvc.perform(deeper(get(BANNERS)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.banners").isArray)
            .andExpect(jsonPath("$.data.banners.length()").value(0))
    }

    @Test
    fun `운영진 권한이 없는 회원은 배너를 등록·수정·관리 조회할 수 없다`() {
        val existing = saveBanner(ACTIVE_COHORT)
        // 디퍼 권한, 권한이 비어 있는 이전 기수 회원(운영진이었더라도 현재 기수 권한이 없다)
        listOf(arrayOf("read:member", "read:session", "create:attendance"), emptyArray<String>()).forEach { authorities ->
            mvc.perform(authenticated(json(post(BANNERS), body()), DEEPER, *authorities)).andExpect(status().isForbidden)
            mvc.perform(authenticated(json(put("$BANNERS/${existing.id}"), body(text = "변경")), DEEPER, *authorities))
                .andExpect(status().isForbidden)
            mvc.perform(authenticated(get(MANAGEMENT), DEEPER, *authorities)).andExpect(status().isForbidden)
        }
        assertThat(banners.all().map { it.text }).containsExactly("기존")
    }

    @Test
    fun `로그인하지 않으면 어떤 배너 API 도 쓸 수 없다`() {
        saveBanner(ACTIVE_COHORT)
        // 회원 ID 를 읽는 API 는 인자 해석에서 401, 나머지는 권한 검사에서 403 으로 막힌다
        listOf(get(BANNERS), json(post(BANNERS), body()), json(put("$BANNERS/1"), body())).forEach {
            mvc.perform(it).andExpect(status().isUnauthorized)
        }
        mvc.perform(get(MANAGEMENT)).andExpect(status().isForbidden)
        assertThat(banners.all().map { it.text }).containsExactly("기존")
        assertThat(storage.calls).isEmpty()
    }

    @Test
    fun `다른 기수의 배너는 수정할 수 없고 관리 목록에도 나오지 않는다`() {
        val previous = saveBanner(CohortId(18))

        mvc.perform(organizer(json(put("$BANNERS/${previous.id}"), body(text = "변경"))))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("COFFEE_CHAT_BANNER-404-01"))
        mvc.perform(organizer(json(put("$BANNERS/999"), body())))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("COFFEE_CHAT_BANNER-404-01"))
        mvc.perform(organizer(get(MANAGEMENT))).andExpect(jsonPath("$.data.banners.length()").value(0))
        mvc.perform(deeper(get(BANNERS))).andExpect(jsonPath("$.data.banners.length()").value(0))
        assertThat(banners.all().single().text).isEqualTo("기존")
    }

    @Test
    fun `현재 기수 배너는 수정되고 수정된 값을 반환한다`() {
        val existing = saveBanner(ACTIVE_COHORT)

        mvc.perform(organizer(json(put("$BANNERS/${existing.id}"), body(text = "변경", displayOrder = "7"))))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data.bannerId").value(existing.id!!.value))
            .andExpect(jsonPath("$.data.text").value("변경"))
            .andExpect(jsonPath("$.data.displayOrder").value(7))

        assertThat(banners.all().single().text).isEqualTo("변경")
    }

    @Test
    fun `잘못된 입력은 400 과 원인별 코드로 거부한다`() {
        mapOf(
            body(startAt = "2027-01-05T00:00:00", endAt = "2027-01-05T00:00:00") to "COFFEE_CHAT_BANNER-400-03",
            body(startAt = "2027-01-06T00:00:00", endAt = "2027-01-05T00:00:00") to "COFFEE_CHAT_BANNER-400-03",
            body(linkUrl = "http://example.com") to "COFFEE_CHAT_BANNER-400-02",
            body(linkUrl = "dpmcore://coffee-chat") to "COFFEE_CHAT_BANNER-400-02",
            body(text = "   ") to "COFFEE_CHAT_BANNER-400-01",
            body(imageId = "999") to "COFFEE_CHAT_BANNER-400-04",
            body(displayOrder = "-1") to "COFFEE_CHAT_BANNER-400-05",
            body(imageId = "null") to "GLOBAL-400-01",
            body(startAt = "null") to "GLOBAL-400-01",
            body(endAt = "2027-01-05 00:00") to "GLOBAL-400-01",
            body(displayOrder = "\"first\"") to "GLOBAL-400-01",
            """{"text":"문구만"}""" to "GLOBAL-400-01",
        ).forEach { (requestBody, code) ->
            mvc.perform(organizer(json(post(BANNERS), requestBody)))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(code))
        }
        assertThat(banners.all()).isEmpty()
    }

    @Test
    fun `OpenAPI 스펙에 배너 경로와 응답 스키마가 빠짐없이 생성된다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val paths = document["paths"]
        val schemas = document["components"]["schemas"]
        val expected =
            mapOf(
                "get $BANNERS" to setOf("200", "401"),
                "get $MANAGEMENT" to setOf("200", "401", "403", "404"),
                "post $BANNERS" to setOf("201", "400", "401", "403", "404"),
                "put $BANNERS/{bannerId}" to setOf("200", "400", "401", "403", "404"),
            )

        expected.forEach { (operation, statuses) ->
            val (method, path) = operation.split(" ")
            val node = paths[path][method]
            // 공통 예외 처리기의 응답(400·403·500)도 함께 실린다
            val declared: Set<String> = node["responses"].fieldNames().asSequence().toSet()
            assertThat(declared.containsAll(statuses)).describedAs("$operation $declared").isTrue()
            assertThat(node["operationId"].asText()).describedAs(operation).doesNotContainPattern("-[A-Za-z0-9_]+$")
            node["responses"].fields().forEach { (status, response) ->
                val schema = response["content"]["application/json"]["schema"]
                assertThat(schema != null && !schema.isEmpty).describedAs("$operation $status").isTrue()
            }
        }
        assertThat(ref(paths[BANNERS]["get"], "200")).endsWith("/CustomResponseCoffeeChatBannersResponse")
        assertThat(ref(paths[MANAGEMENT]["get"], "200")).endsWith("/CustomResponseCoffeeChatBannerManagementListResponse")
        assertThat(ref(paths[BANNERS]["post"], "201")).endsWith("/CustomResponseCoffeeChatBannerManagementResponse")
        assertThat(ref(paths[BANNERS]["post"], "400")).endsWith("/CustomResponseVoid")
        // 회원 ID 는 토큰에서 읽으므로 파라미터로 드러나지 않는다
        assertThat(paths[BANNERS]["get"].path("parameters").isMissingNode).isTrue()
        assertThat(paths["$BANNERS/{bannerId}"]["put"]["parameters"].map { it["name"].asText() }).containsExactly("bannerId")

        listOf("CoffeeChatBannersResponse", "CoffeeChatBannerManagementListResponse", "CoffeeChatBannerManagementResponse").forEach { name ->
            val wrapper = schemas["CustomResponse$name"]
            assertThat(wrapper["properties"]["status"]["type"].asText()).describedAs("$name $wrapper").isEqualTo("string")
            assertThat(wrapper["properties"]["status"].has("enum")).describedAs("$name $wrapper").isFalse()
            assertThat(wrapper["properties"]["data"]["\$ref"].asText()).describedAs("$name $wrapper").endsWith("/$name")
            assertThat(wrapper["required"].map { it.asText() }).describedAs("$name $wrapper").contains("data")
        }
        assertThat(properties(schemas["CoffeeChatBannerResponse"]))
            .containsExactlyInAnyOrder("bannerId", "imageUrl", "imageUrlExpiresAt", "text", "linkUrl")
        assertThat(schemas["CoffeeChatBannerResponse"]["properties"]["imageUrlExpiresAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(properties(schemas["CoffeeChatBannerManagementResponse"]))
            .containsExactlyInAnyOrder("bannerId", "cohortId", "imageId", "text", "linkUrl", "startAt", "endAt", "displayOrder", "createdAt", "updatedAt")
        assertThat(schemas["CoffeeChatBannerSaveRequest"]["required"].map { it.asText() })
            .containsExactlyInAnyOrder("imageId", "text", "linkUrl", "startAt", "endAt")
        val requestProperties = schemas["CoffeeChatBannerSaveRequest"]["properties"]
        assertThat(requestProperties["imageId"]["format"].asText()).isEqualTo("int64")
        assertThat(requestProperties["displayOrder"]["nullable"].asBoolean()).isTrue()
    }

    private fun ref(
        operation: JsonNode,
        status: String,
    ): String = operation["responses"][status]["content"]["application/json"]["schema"]["\$ref"].asText()

    private fun properties(schema: JsonNode): List<String> = schema["properties"].fieldNames().asSequence().toList()

    private fun endpoints(vararg controllers: Class<*>): Set<String> =
        controllers
            .flatMap { controller ->
                controller.declaredMethods
                    .filterNot { it.isSynthetic || it.isBridge }
                    .mapNotNull { method ->
                        val mapping =
                            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                                ?: return@mapNotNull null
                        val authority = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize::class.java)?.value ?: "permitAll"
                        "${mapping.method.single()} ${mapping.path.firstOrNull().orEmpty()} $authority"
                    }
            }.toSet()

    private fun saveBanner(cohortId: CohortId): CoffeeChatBanner =
        banners.save(
            CoffeeChatBanner.create(
                cohortId = cohortId,
                imageId = IMAGE_ID,
                text = "기존",
                linkUrl = "https://example.com",
                startAt = NOW.minus(Duration.ofDays(1)),
                endAt = NOW.plus(Duration.ofDays(1)),
                displayOrder = 0,
                now = NOW,
            ),
        )

    private fun stubMember(
        memberId: Long,
        cohortId: CohortId,
    ) {
        `when`(members.getMemberById(MemberId(memberId))).thenReturn(
            Member(
                id = MemberId(memberId),
                name = "테스트",
                signupEmail = "member$memberId@example.com",
                status = MemberStatus.ACTIVE,
                memberCohorts = listOf(MemberCohort(MemberCohortId(memberId), MemberId(memberId), cohortId)),
            ),
        )
    }

    private fun body(
        imageId: String = IMAGE_ID.value.toString(),
        text: String = "커피챗 후기 남기고 선물 받기",
        linkUrl: String = "https://example.com/events/coffee-chat",
        startAt: String = "2026-12-29T00:00:00",
        endAt: String = "2027-01-05T00:00:00",
        displayOrder: String? = null,
    ): String {
        fun quoted(value: String) = if (value == "null") value else "\"$value\""
        val order = displayOrder?.let { ""","displayOrder":$it""" }.orEmpty()
        return """{"imageId":$imageId,"text":"$text","linkUrl":"$linkUrl","startAt":${quoted(startAt)},"endAt":${quoted(endAt)}$order}"""
    }

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

    private fun organizer(request: MockHttpServletRequestBuilder) = authenticated(request, ORGANIZER, "read:member", "update:member", "update:attendance")

    private fun deeper(request: MockHttpServletRequestBuilder) = authenticated(request, DEEPER, "read:member", "read:session")

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        memberId: Long,
        vararg authorities: String,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(UsernamePasswordAuthenticationToken(memberId.toString(), null, authorities.map(::SimpleGrantedAuthority))),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(
        CoffeeChatBannerQueryController::class,
        CoffeeChatBannerCommandController::class,
        CoffeeChatBannerQueryService::class,
        CoffeeChatBannerCommandService::class,
        ImageQueryService::class,
        GlobalExceptionHandler::class,
        SwaggerConfig::class,
        SwaggerConvertersConfig::class,
        OperationIdCustomizer::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config(
        private val objectMapper: ObjectMapper,
    ) : WebMvcConfigurer {
        @Bean fun banners(): FakeCoffeeChatBannerPersistencePort = FakeCoffeeChatBannerPersistencePort()

        @Bean fun images(): FakeImagePersistencePort = FakeImagePersistencePort()

        @Bean fun storage(): FakeImageStoragePort = FakeImageStoragePort()

        @Bean fun imageStorageProperties(): ImageStorageProperties = ImageStorageProperties()

        @Bean fun members(): MemberQueryUseCase = mock(MemberQueryUseCase::class.java)

        @Bean fun cohorts(): CohortQueryUseCase = mock(CohortQueryUseCase::class.java)

        @Bean fun clock(): Clock = MutableClock(NOW)

        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver())
        }

        // 운영과 같은 ObjectMapper(시각을 ISO 문자열로 직렬화)를 쓴다.
        override fun extendMessageConverters(converters: MutableList<HttpMessageConverter<*>>) {
            converters.filterIsInstance<MappingJackson2HttpMessageConverter>().forEach { it.objectMapper = objectMapper }
        }

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http
                .csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private companion object {
        const val BANNERS = "/v1/coffee-chats/banners"
        const val MANAGEMENT = "/v1/coffee-chats/banners/management"
        const val ORGANIZER = 1L
        const val DEEPER = 2L
        val ACTIVE_COHORT = CohortId(19)
        val IMAGE_ID = ImageId(12L)

        // 2026-12-29 13:00 KST
        val NOW: Instant = Instant.parse("2026-12-29T04:00:00Z")
    }
}
