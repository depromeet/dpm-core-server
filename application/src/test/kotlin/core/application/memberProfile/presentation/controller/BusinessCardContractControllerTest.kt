package core.application.memberProfile.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.BusinessCardTestFixture
import core.domain.auth.vo.SubjectType
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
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
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.http.MediaType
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
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 명함 API 계약 테스트. 컨트롤러와 실제 서비스를 Fake 포트 위에 올려 HTTP 계약을 확인한다.
 * - 경로·메서드·권한이 고정이고, 현재 기수 역할이 없는 사람(P-GUEST-OLD)은 403 이다.
 * - 모든 경로가 로그인 회원 ID 를 쓰므로 익명은 401 이다.
 * - 저장은 토큰의 회원 본인 명함에만 반영되고, 요청에 넣은 이름·파트·기수·팀은 반영되지 않는다.
 * - OpenAPI 에 경로·응답·스키마가 의도대로 선언된다.
 */
@SpringJUnitConfig(BusinessCardContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class BusinessCardContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: BusinessCardTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.deeper(1, name = "가람", teamNumber = 3, part = MemberPart.SERVER)
        fixture.deeper(2, name = "나래", teamNumber = 5, part = MemberPart.DESIGN)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    context.getBean("springSecurityFilterChain", Filter::class.java),
                )
                .build()
    }

    @Test
    fun `명함 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(BusinessCardQueryController::class.java, BusinessCardCommandController::class.java))
            .containsExactlyInAnyOrder(
                "GET /v1/members/me/profile/business-card hasAuthority('read:member')",
                "PUT /v1/members/me/profile/business-card hasAuthority('read:member')",
                "GET /v1/members/me/profile/business-card/preview hasAuthority('read:member')",
                "PATCH /v1/members/me/profile/business-card/visibility hasAuthority('read:member')",
                "GET /v1/members/{memberId}/profile/business-card hasAuthority('read:member')",
            )
    }

    @Test
    fun `현재 기수 역할이 없으면 모든 명함 API 가 403 이다`() {
        allEndpoints().forEach { mvc.perform(authenticated(it)).andExpect(status().isForbidden) }
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `익명이 명함 경로를 부르면 401 이다`() {
        // @CurrentMemberId 해석이 권한 검사보다 먼저 실패한다.
        allEndpoints().forEach {
            mvc.perform(it).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("GLOBAL-401-01"))
        }
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `롤링페이퍼 외부인 토큰으로 명함 경로를 부르면 403 JWT-403-1 이다`() {
        // 회원 전용 해석기(@CurrentMemberId)가 토큰의 주체 유형을 보고 막는다. read:member 권한이 있어도 같다.
        allEndpoints().forEach {
            mvc.perform(authenticated(it, READ_MEMBER, credentials = EXTERNAL_TOKEN))
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("JWT-403-1"))
        }
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `비공개로 바꾸면 다른 디퍼는 404 이고 본인은 내 명함과 미리보기를 볼 수 있다`() {
        mvc.perform(authenticated(json(put(MY_CARD), FULL_BODY), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isPublic").value(true))

        mvc.perform(authenticated(json(patch(MY_VISIBILITY), PRIVATE_BODY), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isPublic").value(false))
            .andExpect(jsonPath("$.data.introduction").value("서버 개발자입니다"))

        mvc.perform(authenticated(get("/v1/members/1/profile/business-card"), READ_MEMBER, actorMemberId = 2))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        mvc.perform(authenticated(get(MY_CARD), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isPublic").value(false))
        mvc.perform(authenticated(get(MY_PREVIEW), READ_MEMBER)).andExpect(status().isOk)
    }

    @Test
    fun `공개 여부 변경은 명함이 있어야 하고 isPublic 이 필수다`() {
        mvc.perform(authenticated(json(patch(MY_VISIBILITY), PRIVATE_BODY), READ_MEMBER))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        listOf("{}", """{"isPublic":null}""", """{"isPublic":"아니요"}""").forEach { body ->
            mvc.perform(authenticated(json(patch(MY_VISIBILITY), body), READ_MEMBER))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        }
    }

    @Test
    fun `isPublic 은 JSON boolean 만 받고 숫자·문자열·null·누락은 공개 여부를 바꾸지 못한다`() {
        mvc.perform(authenticated(json(put(MY_CARD), FULL_BODY), READ_MEMBER)).andExpect(status().isOk)
        val invalidBodies =
            listOf("1", "0", "\"true\"", "\"false\"", "\"\"", "1.0", "[true]", "{}", "null").map { """{"isPublic":$it}""" } + "{}"

        // 공개 상태에서는 false 로, 비공개 상태에서는 true 로 바뀔 수 있는 값까지 모두 거절해야 한다.
        listOf(true, false).forEach { current ->
            mvc.perform(authenticated(json(patch(MY_VISIBILITY), """{"isPublic":$current}"""), READ_MEMBER)).andExpect(status().isOk)
            invalidBodies.forEach { body ->
                val response = mvc.perform(authenticated(json(patch(MY_VISIBILITY), body), READ_MEMBER)).andReturn().response
                assertThat(response.status).describedAs(body).isEqualTo(400)
                assertThat(mapper.readTree(response.contentAsString)["code"].asText()).describedAs(body).isEqualTo("GLOBAL-400-01")
            }
            mvc.perform(authenticated(get(MY_CARD), READ_MEMBER)).andExpect(jsonPath("$.data.isPublic").value(current))
        }
    }

    @Test
    fun `디퍼 명함 조회의 memberId 형식이 틀리면 400 이다`() {
        // 문자, Long 범위 초과, 소수
        listOf("abc", "9223372036854775808", "1.5").forEach { memberId ->
            mvc.perform(authenticated(get("/v1/members/$memberId/profile/business-card"), READ_MEMBER))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        }
    }

    @Test
    fun `소속 구분 없이 소속명만 보내도 저장된다`() {
        mvc.perform(authenticated(json(put(MY_CARD), """{"affiliationName":"디프만","interests":[]}"""), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.affiliationType").isEmpty)
            .andExpect(jsonPath("$.data.affiliationName").value("디프만"))
        mvc.perform(authenticated(json(put(MY_CARD), """{"affiliationType":"ENROLLED","interests":[]}"""), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.affiliationType").value("ENROLLED"))
            .andExpect(jsonPath("$.data.affiliationName").isEmpty)
    }

    @Test
    fun `등록 전 내 명함은 registered=false 이고 저장하면 true 가 된다`() {
        mvc.perform(authenticated(get(MY_CARD), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.registered").value(false))
            .andExpect(jsonPath("$.data.name").value("가람"))
            .andExpect(jsonPath("$.data.cohort").value("19"))
            .andExpect(jsonPath("$.data.teamNumber").value(3))
            .andExpect(jsonPath("$.data.part").value("SERVER"))
            .andExpect(jsonPath("$.data.affiliationType").isEmpty)
            .andExpect(jsonPath("$.data.introduction").isEmpty)
            .andExpect(jsonPath("$.data.interests").isEmpty)

        mvc.perform(authenticated(json(put(MY_CARD), FULL_BODY), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.registered").value(true))
            .andExpect(jsonPath("$.data.affiliationType").value("EMPLOYED"))
            .andExpect(jsonPath("$.data.affiliationName").value("디프만"))
            .andExpect(jsonPath("$.data.introduction").value("서버 개발자입니다"))
            .andExpect(jsonPath("$.data.interests[0]").value("백엔드"))
            .andExpect(jsonPath("$.data.interests[1]").value("커피"))

        mvc.perform(authenticated(get(MY_CARD), READ_MEMBER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.registered").value(true))
            .andExpect(jsonPath("$.data.interests.length()").value(2))
    }

    @Test
    fun `요청에 이름·파트·기수·팀·회원 ID 를 넣어도 반영되지 않고 토큰의 본인 명함만 저장된다`() {
        val body =
            """
            {
              "memberId": 2, "name": "다른이름", "cohort": "1", "teamNumber": 9, "part": "WEB",
              "affiliationType": "EMPLOYED", "affiliationName": "디프만", "introduction": "소개", "interests": ["커피"]
            }
            """.trimIndent()

        mvc.perform(authenticated(json(put(MY_CARD), body), READ_MEMBER, actorMemberId = 1))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.memberId").value(1))
            .andExpect(jsonPath("$.data.name").value("가람"))
            .andExpect(jsonPath("$.data.cohort").value("19"))
            .andExpect(jsonPath("$.data.teamNumber").value(3))
            .andExpect(jsonPath("$.data.part").value("SERVER"))

        assertThat(fixture.cards.all().map { it.memberId }).containsExactly(MemberId(1))
        // 다른 회원(2)의 프로필과 명함은 그대로다.
        mvc.perform(authenticated(get("/v1/members/2/profile/business-card"), READ_MEMBER, actorMemberId = 1))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
    }

    @Test
    fun `다른 회원의 명함을 수정하는 경로는 없다`() {
        listOf(
            json(put("/v1/members/2/profile/business-card"), FULL_BODY),
            json(post("/v1/members/2/profile/business-card"), FULL_BODY),
            json(patch("/v1/members/2/profile/business-card"), FULL_BODY),
        ).forEach {
            mvc.perform(authenticated(it, READ_MEMBER, actorMemberId = 1)).andExpect(status().isMethodNotAllowed)
        }
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `저장 요청 형식이 틀리면 400 이다`() {
        // interests 누락
        mvc.perform(authenticated(json(put(MY_CARD), """{"introduction":"소개"}"""), READ_MEMBER))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        // 재직·재학 외의 소속 구분
        mvc.perform(authenticated(json(put(MY_CARD), """{"affiliationType":"GRADUATED","interests":[]}"""), READ_MEMBER))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        // 소개 301자
        val tooLong = mapper.writeValueAsString(mapOf("introduction" to "가".repeat(301), "interests" to emptyList<String>()))
        mvc.perform(authenticated(json(put(MY_CARD), tooLong), READ_MEMBER))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("BUSINESS_CARD-400-02"))
        // 관심사 공백·중복
        mvc.perform(authenticated(json(put(MY_CARD), """{"interests":["커피"," "]}"""), READ_MEMBER))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("BUSINESS_CARD-400-03"))
        mvc.perform(authenticated(json(put(MY_CARD), """{"interests":["커피","커피"]}"""), READ_MEMBER))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("BUSINESS_CARD-400-04"))
        assertThat(fixture.cards.all()).isEmpty()
    }

    @Test
    fun `디퍼 명함 조회와 미리보기는 같은 형태이고 등록한 소셜 링크만 내려준다`() {
        mvc.perform(authenticated(json(put(MY_CARD), FULL_BODY), READ_MEMBER, actorMemberId = 2)).andExpect(status().isOk)
        fixture.socialBadges.replaceAll(
            MemberId(2),
            listOf(SocialBadge.create(MemberId(2), SocialBadgeType.BEHANCE, "https://behance.net/narae")),
        )

        val seenByOther =
            data(mvc.perform(authenticated(get("/v1/members/2/profile/business-card"), READ_MEMBER, actorMemberId = 1)))
        val preview = data(mvc.perform(authenticated(get(MY_PREVIEW), READ_MEMBER, actorMemberId = 2)))

        assertThat(preview).isEqualTo(seenByOther)
        assertThat(seenByOther.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(
                "memberId",
                "name",
                "cohort",
                "teamNumber",
                "part",
                "affiliationType",
                "affiliationName",
                "introduction",
                "interests",
                "socialBadges",
            )
        assertThat(seenByOther["name"].asText()).isEqualTo("나래")
        assertThat(seenByOther["socialBadges"]).hasSize(1)
        assertThat(seenByOther["socialBadges"][0]["type"].asText()).isEqualTo("BEHANCE")
    }

    @Test
    fun `명함이 없거나 조회 대상이 아니면 404 코드로 구분한다`() {
        // 대상이지만 명함 미등록
        mvc.perform(authenticated(get("/v1/members/2/profile/business-card"), READ_MEMBER))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        mvc.perform(authenticated(get(MY_PREVIEW), READ_MEMBER))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        // 조회 대상 기준 밖(없는 회원 포함)
        mvc.perform(authenticated(get("/v1/members/9999999/profile/business-card"), READ_MEMBER))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("MEMBER-404-04"))
    }

    @Test
    fun `OpenAPI 에 명함 경로·응답·스키마가 선언된다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val paths = document["paths"]
        val operations =
            listOf(
                Triple(MY_CARD, "get", listOf("200", "401", "403", "404")),
                Triple(MY_CARD, "put", listOf("200", "400", "401", "403", "404")),
                Triple(MY_PREVIEW, "get", listOf("200", "401", "403", "404")),
                Triple(MY_VISIBILITY, "patch", listOf("200", "400", "401", "403", "404")),
                Triple("/v1/members/{memberId}/profile/business-card", "get", listOf("200", "400", "401", "403", "404")),
            )
        operations.forEach { (path, method, statuses) ->
            val operation = paths.path(path).path(method)
            assertTrue(!operation.isMissingNode, "$method $path 없음")
            assertTrue(!Regex("-[A-Za-z0-9_]+$").containsMatchIn(operation["operationId"].asText()), "operationId 맹글링: $path")
            statuses.forEach { status ->
                val response = operation.path("responses").path(status)
                assertTrue(!response.isMissingNode, "$method $path $status 응답 없음")
                response.path("content").forEach { media ->
                    assertTrue(media.path("schema").has("\$ref"), "$method $path $status schema 없음")
                }
            }
        }
        assertThat(paths[MY_CARD]["get"]["responses"]["200"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .endsWith("/CustomResponseMyBusinessCardResponse")
        assertThat(paths[MY_PREVIEW]["get"]["responses"]["200"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .endsWith("/CustomResponseBusinessCardResponse")
        assertThat(paths[MY_CARD]["put"]["responses"]["400"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .endsWith("/CustomResponseVoid")

        val schemas = document["components"]["schemas"]
        assertTrue(schemas.has("CustomResponseVoid"), "CustomResponseVoid 스키마 없음")
        listOf("CustomResponseMyBusinessCardResponse", "CustomResponseBusinessCardResponse").forEach { name ->
            assertThat(schemas[name]["properties"]["status"]["type"].asText()).isEqualTo("string")
            assertTrue(!schemas[name]["properties"]["status"].has("enum"), "$name.status 에 enum 이 남아있다")
        }
        // 요청으로 바꿀 수 있는 것은 소속·소개·관심사뿐이다.
        assertThat(schemas["BusinessCardSaveRequest"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("affiliationType", "affiliationName", "introduction", "interests")
        assertThat(schemas["BusinessCardSaveRequest"]["properties"]["affiliationType"]["enum"].map { it.asText() })
            .containsExactly("EMPLOYED", "ENROLLED")
        assertThat(schemas["BusinessCardSaveRequest"]["properties"]["interests"]["items"]["type"].asText()).isEqualTo("string")
        assertTrue(schemas["MyBusinessCardResponse"]["properties"].has("registered"), "registered 없음")
        assertTrue(schemas["MyBusinessCardResponse"]["properties"].path("isPublic").path("nullable").asBoolean(false), "isPublic 없음")
        assertThat(schemas["BusinessCardVisibilityRequest"]["properties"]["isPublic"].path("description").asText()).isNotBlank()
        assertThat(schemas["BusinessCardVisibilityRequest"]["properties"].fieldNames().asSequence().toList()).containsExactly("isPublic")
        assertTrue(!schemas["BusinessCardResponse"]["properties"].has("isPublic"), "다른 디퍼용 응답에 isPublic 이 있다")
        assertTrue(!schemas["BusinessCardResponse"]["properties"].has("registered"), "다른 디퍼용 응답에 registered 가 있다")
        assertThat(schemas["BusinessCardResponse"]["properties"]["interests"]["items"]["type"].asText()).isEqualTo("string")
        // null 이 내려갈 수 있는 필드만 nullable 이고, 파트 열거값은 중복 없이 한 번씩만 나온다.
        listOf("BusinessCardResponse", "MyBusinessCardResponse").forEach { name ->
            val properties = schemas[name]["properties"]
            listOf("teamNumber", "part", "affiliationType", "affiliationName", "introduction").forEach { field ->
                assertTrue(properties[field].path("nullable").asBoolean(false), "$name.$field 가 nullable 이 아니다")
            }
            listOf("memberId", "name", "cohort", "interests", "socialBadges").forEach { field ->
                assertTrue(!properties[field].has("nullable"), "$name.$field 가 nullable 로 표기됐다")
            }
            assertThat(properties["part"]["enum"].map { it.asText() }).containsExactly("WEB", "SERVER", "DESIGN", "IOS", "ANDROID")
            assertThat(properties["affiliationType"]["enum"].map { it.asText() }).containsExactly("EMPLOYED", "ENROLLED")
        }
        assertThat(schemas["BusinessCardResponse"]["properties"]["socialBadges"]["items"]["\$ref"].asText())
            .endsWith("/SocialBadgeResponse")
    }

    private fun allEndpoints(): List<MockHttpServletRequestBuilder> =
        listOf(
            get(MY_CARD),
            json(put(MY_CARD), FULL_BODY),
            get(MY_PREVIEW),
            json(patch(MY_VISIBILITY), PRIVATE_BODY),
            get("/v1/members/2/profile/business-card"),
        )

    private fun data(actions: ResultActions): JsonNode {
        val body = actions.andExpect(status().isOk).andReturn().response.contentAsByteArray
        return mapper.readTree(body)["data"]
    }

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        vararg authorities: String,
        actorMemberId: Long = 1,
        credentials: String? = null,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(actorMemberId.toString(), credentials, authorities.map(::SimpleGrantedAuthority)),
            ),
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
                            AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize::class.java)?.value
                                ?: "permitAll"
                        "${mapping.method.single()} ${mapping.path.firstOrNull().orEmpty()} $authority"
                    }
            }.toSet()

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(
        BusinessCardQueryController::class,
        BusinessCardCommandController::class,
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
        // 토큰의 주체 유형만 알려 주는 대역. EXTERNAL_TOKEN 만 롤링페이퍼 외부인이고 나머지는 회원으로 본다.
        private val jwtTokenProvider: JwtTokenProvider =
            mock(JwtTokenProvider::class.java).also {
                `when`(it.getSubjectType(EXTERNAL_TOKEN)).thenReturn(SubjectType.EXTERNAL_MEMBER)
            }

        @Bean
        fun businessCardTestFixture(): BusinessCardTestFixture = BusinessCardTestFixture()

        @Bean
        fun businessCardQueryService(fixture: BusinessCardTestFixture): BusinessCardQueryService = fixture.queryService

        @Bean
        fun businessCardCommandService(fixture: BusinessCardTestFixture): BusinessCardCommandService = fixture.commandService

        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver(jwtTokenProvider))
        }

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http.csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private companion object {
        const val MY_CARD = "/v1/members/me/profile/business-card"
        const val MY_PREVIEW = "/v1/members/me/profile/business-card/preview"
        const val MY_VISIBILITY = "/v1/members/me/profile/business-card/visibility"
        const val PRIVATE_BODY = """{"isPublic":false}"""
        const val READ_MEMBER = "read:member"
        const val EXTERNAL_TOKEN = "external-member-token"
        const val FULL_BODY =
            """{"affiliationType":"EMPLOYED","affiliationName":"디프만","introduction":"서버 개발자입니다","interests":["백엔드","커피"]}"""
    }
}
