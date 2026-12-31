package core.application.coffeeChat.stats.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.stats.application.service.CoffeeChatStatsQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.controller.BusinessCardQueryController
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatStatsTestFixture
import core.application.support.CoffeeChatStatsTestFixture.Companion.NOW
import core.domain.auth.vo.SubjectType
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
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
import java.time.Duration

/**
 * 명함의 커피챗 지표 API 계약 테스트. 컨트롤러와 실제 서비스를 Fake 포트 위에 올려 HTTP 계약을 확인한다.
 * - 경로·메서드·권한이 고정이고, 접근 규칙(권한 없음 403, 익명 401, 대상 404)이 디퍼 명함 조회와 같다.
 * - 응답에는 집계 값만 있다. 개별 후기·본문·작성자·약속·노쇼를 알 수 있는 필드가 없다.
 * - 값이 없을 때 비율·평균·요약은 null 로, 신청 건수는 0 으로 내려간다. 후기 작성자가 3명 미만이면 후기 건수는 null, 키워드는 빈 배열이다.
 * - OpenAPI 에 경로·응답·스키마가 의도대로 선언된다.
 */
@SpringJUnitConfig(CoffeeChatStatsContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatStatsContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatStatsTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        (1L..6L).forEach { fixture.deeper(it) }
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    context.getBean("springSecurityFilterChain", Filter::class.java),
                )
                .build()
    }

    @Test
    fun `커피챗 지표 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatStatsQueryController::class.java))
            .containsExactlyInAnyOrder(
                "GET /v1/members/{memberId}/profile/business-card/coffee-chat-stats hasAuthority('read:member')",
            )
    }

    @Test
    fun `현재 기수 역할이 없으면 403 이다`() {
        // P-GUEST-OLD: 로그인은 했지만 현재 기수 권한이 없다. 다른 권한만 있어도 같다.
        mvc.perform(authenticated(get(stats(2)))).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        mvc.perform(authenticated(get(stats(2)), "read:session")).andExpect(status().isForbidden)
        assertThat(fixture.stats.calls).isEmpty()
    }

    @Test
    fun `익명이 부르면 디퍼 명함 조회와 같이 401 이다`() {
        // 조회하는 회원 ID 를 읽는 경로라 권한 검사보다 먼저 인자 해석에서 막힌다.
        listOf(get(stats(2)), get(card(2))).forEach {
            mvc.perform(it).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("GLOBAL-401-01"))
        }
        assertThat(fixture.stats.calls).isEmpty()
    }

    @Test
    fun `롤링페이퍼 외부인 토큰으로 부르면 read_member 권한이 있어도 403 JWT-403-1 이다`() {
        mvc.perform(authenticated(get(stats(2)), READ_MEMBER, credentials = EXTERNAL_TOKEN))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("JWT-403-1"))
        assertThat(fixture.stats.calls).isEmpty()
    }

    @Test
    fun `memberId 형식이 틀리면 400 이고 본인용 me 경로는 없다`() {
        // 문자, Long 범위 초과, 소수. me 도 숫자가 아니라 같은 400 이다(본인 지표는 본인 ID 로 조회한다).
        listOf("abc", "9223372036854775808", "1.5", "me").forEach { memberId ->
            mvc.perform(authenticated(get("/v1/members/$memberId/profile/business-card/coffee-chat-stats"), READ_MEMBER))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        }
    }

    @Test
    fun `조회만 할 수 있다`() {
        listOf(post(stats(2)), put(stats(2)), patch(stats(2)), delete(stats(2))).forEach {
            mvc.perform(authenticated(it, READ_MEMBER)).andExpect(status().isMethodNotAllowed)
        }
    }

    @Test
    fun `명함이 없거나 조회 대상이 아니면 디퍼 명함 조회와 같은 404 코드다`() {
        fixture.deeper(7, card = false)
        fixture.cards.loseEligibility(fixture.deeper(8))

        // 대상이지만 명함 미등록
        listOf(stats(7), card(7)).forEach {
            mvc.perform(authenticated(get(it), READ_MEMBER))
                .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        }
        // 비공개 명함: 다른 회원에게는 미등록과 같은 응답이다
        fixture.cards.commandService.changeMyVisibility(fixture.deeper(9), isPublic = false)
        listOf(stats(9), card(9)).forEach {
            mvc.perform(authenticated(get(it), READ_MEMBER))
                .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("BUSINESS_CARD-404-01"))
        }
        // 조회 대상 기준 밖(명함은 있지만 현재 기수 활동 회원이 아님, 없는 회원)
        listOf(stats(8), card(8), stats(9_999_999), card(9_999_999)).forEach {
            mvc.perform(authenticated(get(it), READ_MEMBER))
                .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("MEMBER-404-04"))
        }
        assertThat(fixture.stats.calls).isEmpty()
    }

    @Test
    fun `받은 신청과 후기가 없으면 신청 건수는 0, 비율·평균·요약과 후기 건수는 null, 키워드는 빈 배열이다`() {
        val data = data(mvc.perform(authenticated(get(stats(2)), READ_MEMBER)))

        assertThat(data["response"]["settledRequestCount"].asLong()).isZero()
        assertThat(data["response"]["respondedInTimeCount"].asLong()).isZero()
        // 필드는 있고 값이 null 이다. 0 이나 빈 문자열로 채우지 않는다.
        assertTrue(data["response"].has("responseRate") && data["response"]["responseRate"].isNull)
        assertTrue(data["response"].has("averageResponseSeconds") && data["response"]["averageResponseSeconds"].isNull)
        assertReviewsHidden(data)
        assertTrue(data.has("summary") && data["summary"].isNull)
    }

    @Test
    fun `후기 작성자가 0명 1명 2명이면 응답 본문이 한 글자도 다르지 않고 3명이면 공개한다`() {
        val port = fixture.stats

        fun body() = mvc.perform(authenticated(get(stats(2)), READ_MEMBER)).andExpect(status().isOk).andReturn().response.contentAsString
        val none = body()
        // 회원 2 가 보낸 약속이라 응답 통계는 움직이지 않는다. 같은 사람이 두 번 쓰는 것과 노쇼 접수도 섞는다.
        listOf(1L, 1L, 3L).forEach { writer ->
            port.review(port.appointment(2, writer), writerId = writer, comment = COMMENT)
            assertThat(body()).isEqualTo(none)
        }
        port.review(port.appointment(2, 5), writerId = 5, type = CoffeeChatReviewType.NO_SHOW)
        assertThat(body()).isEqualTo(none)
        assertReviewsHidden(mapper.readTree(none)["data"])

        port.review(port.appointment(2, 4), writerId = 4)
        val disclosed = mapper.readTree(body())["data"]
        assertThat(disclosed["reviewKeywords"]["reviewCount"].asLong()).isEqualTo(4)
        assertThat(disclosed["reviewKeywords"]["writerCount"].asLong()).isEqualTo(3)
        assertThat(disclosed["reviewKeywords"]["keywords"]).hasSize(CoffeeChatReviewKeyword.entries.size)
    }

    @Test
    fun `응답에는 집계 값만 있고 개별 후기·본문·작성자·약속·노쇼를 알 수 있는 필드가 없다`() {
        seed()

        val body = mvc.perform(authenticated(get(stats(2)), READ_MEMBER, actorMemberId = 1)).andExpect(status().isOk).andReturn().response
        val data = mapper.readTree(body.contentAsByteArray)["data"]

        assertThat(fields(data)).containsExactlyInAnyOrder("response", "reviewKeywords", "summary")
        assertThat(fields(data["response"]))
            .containsExactlyInAnyOrder("settledRequestCount", "respondedInTimeCount", "responseRate", "averageResponseSeconds")
        assertThat(fields(data["reviewKeywords"])).containsExactlyInAnyOrder("reviewCount", "writerCount", "keywords")
        data["reviewKeywords"]["keywords"].forEach {
            assertThat(fields(it)).containsExactlyInAnyOrder("keyword", "count", "rate")
        }

        // 받은 신청 3건(수락 1, 거절 1, 무응답 1), 만난 후기 3건(한 줄 후기 1건), 노쇼 접수 1건
        assertThat(data["response"]["settledRequestCount"].asLong()).isEqualTo(3)
        assertThat(data["response"]["respondedInTimeCount"].asLong()).isEqualTo(2)
        assertThat(data["response"]["responseRate"].asInt()).isEqualTo(67)
        assertThat(data["response"]["averageResponseSeconds"].asLong()).isEqualTo(5_400)
        assertThat(data["reviewKeywords"]["reviewCount"].asLong()).isEqualTo(3)
        assertThat(data["reviewKeywords"]["writerCount"].asLong()).isEqualTo(3)
        assertThat(data["reviewKeywords"]["keywords"].map { "${it["keyword"].asText()}:${it["count"].asLong()}:${it["rate"].asInt()}" })
            .containsExactly(
                "COMFORTABLE:3:100",
                "INDUSTRY_INSIGHT:1:33",
                "NEW_PERSPECTIVE:0:0",
                "WELL_PREPARED:0:0",
                "CLEAR_EXPLANATION:0:0",
            )
        assertTrue(data["summary"].isNull)

        // 한 줄 후기 본문, 노쇼, 작성자·약속 식별값이 응답 어디에도 없다.
        val raw = body.getContentAsString(Charsets.UTF_8)
        listOf(COMMENT, "NO_SHOW", "noShow", "MET", "writerId", "requestId", "memberId", "comment\"", "reviews\"", "summarySource", "commentCount", "TestAccount").forEach {
            assertThat(raw).describedAs(it).doesNotContain(it)
        }
    }

    @Test
    fun `본인 ID 로 조회해도 다른 디퍼가 보는 값과 같다`() {
        seed()

        val seenByOther = data(mvc.perform(authenticated(get(stats(2)), READ_MEMBER, actorMemberId = 1)))
        val seenBySelf = data(mvc.perform(authenticated(get(stats(2)), READ_MEMBER, actorMemberId = 2)))

        assertThat(seenBySelf).isEqualTo(seenByOther)
    }

    @Test
    fun `OpenAPI 에 커피챗 지표 경로·응답·스키마가 선언된다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val operation = document["paths"].path(STATS_PATH).path("get")
        assertTrue(!operation.isMissingNode, "get $STATS_PATH 없음")
        assertTrue(!Regex("-[A-Za-z0-9_]+$").containsMatchIn(operation["operationId"].asText()), "operationId 맹글링")
        listOf("200", "400", "401", "403", "404").forEach { status ->
            val response = operation.path("responses").path(status)
            assertTrue(!response.isMissingNode, "$status 응답 없음")
            response.path("content").forEach { media -> assertTrue(media.path("schema").has("\$ref"), "$status schema 없음") }
        }
        assertThat(operation["responses"]["200"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .endsWith("/CustomResponseCoffeeChatStatsResponse")
        assertThat(operation["responses"]["404"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .endsWith("/CustomResponseVoid")

        val schemas = document["components"]["schemas"]
        assertTrue(schemas.has("CustomResponseVoid"), "CustomResponseVoid 스키마 없음")
        assertTrue(!schemas["CustomResponseCoffeeChatStatsResponse"]["properties"]["status"].has("enum"), "status 에 enum 이 남아있다")

        val stats = schemas["CoffeeChatStatsResponse"]["properties"]
        assertThat(stats.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("response", "reviewKeywords", "summary")
        assertThat(stats["summary"]["type"].asText()).isEqualTo("string")
        assertTrue(stats["summary"].path("nullable").asBoolean(false), "summary 가 nullable 이 아니다")
        assertThat(stats["response"]["\$ref"].asText()).endsWith("/CoffeeChatResponseStatsResponse")
        assertThat(stats["reviewKeywords"]["\$ref"].asText()).endsWith("/CoffeeChatReviewKeywordStatsResponse")

        // null 이 내려갈 수 있는 필드만 nullable 이다.
        val response = schemas["CoffeeChatResponseStatsResponse"]["properties"]
        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("settledRequestCount", "respondedInTimeCount", "responseRate", "averageResponseSeconds")
        listOf("responseRate", "averageResponseSeconds").forEach { field ->
            assertTrue(response[field].path("nullable").asBoolean(false), "$field 가 nullable 이 아니다")
        }
        listOf("settledRequestCount", "respondedInTimeCount").forEach { field ->
            assertTrue(!response[field].has("nullable"), "$field 가 nullable 로 표기됐다")
        }

        val keywordStats = schemas["CoffeeChatReviewKeywordStatsResponse"]["properties"]
        assertThat(keywordStats.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("reviewCount", "writerCount", "keywords")
        listOf("reviewCount", "writerCount").forEach { field ->
            assertTrue(keywordStats[field].path("nullable").asBoolean(false), "$field 가 nullable 이 아니다")
        }
        assertTrue(!keywordStats["keywords"].has("nullable"), "keywords 가 nullable 로 표기됐다")
        assertThat(keywordStats["keywords"]["items"]["\$ref"].asText()).endsWith("/CoffeeChatReviewKeywordCountResponse")
        val keyword = schemas["CoffeeChatReviewKeywordCountResponse"]["properties"]
        assertThat(keyword.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("keyword", "count", "rate")
        // 키워드 열거값은 선언 순서대로 한 번씩만 나온다.
        assertThat(keyword["keyword"]["enum"].map { it.asText() })
            .containsExactlyElementsOf(CoffeeChatReviewKeyword.entries.map { it.name })
        listOf("keyword", "count", "rate").forEach { field ->
            assertTrue(!keyword[field].has("nullable"), "$field 가 nullable 로 표기됐다")
        }
        // 한 줄 후기의 건수·작성자 수를 담던 스키마가 없다.
        assertTrue(!schemas.has("CoffeeChatSummarySourceResponse"), "CoffeeChatSummarySourceResponse 스키마가 남아 있다")
        // 개별 후기나 노쇼를 담는 스키마가 이 API 때문에 생기지 않는다.
        assertThat(schemas.fieldNames().asSequence().filter { it.contains("NoShow", ignoreCase = true) }.toList()).isEmpty()
    }

    /** 회원 2 가 받은 신청 3건(수락·거절·무응답)과 보낸 신청 1건, 받은 만난 후기 3건과 노쇼 접수 1건. */
    private fun seed() {
        val stats = fixture.stats
        val requestedAt = NOW.minus(Duration.ofDays(15))
        stats.request(1, 2, CoffeeChatRequestStatus.REJECTED, requestedAt, respondedAfter = Duration.ofHours(1))
        stats.request(3, 2, CoffeeChatRequestStatus.PENDING, requestedAt)
        stats.request(2, 4, CoffeeChatRequestStatus.REJECTED, requestedAt, respondedAfter = Duration.ofHours(9))
        // appointment 는 한 시간 뒤에 수락한 확정 약속이다. (1시간 + 2시간) ÷ 2 = 1시간 30분이 되도록 하나를 2시간으로 넣는다.
        val accepted =
            stats.request(
                requesterId = 1,
                receiverId = 2,
                status = CoffeeChatRequestStatus.CONFIRMED,
                requestedAt = requestedAt,
                respondedAfter = Duration.ofHours(2),
                confirmedStartAt = CoffeeChatStatsTestFixture.MEETING_AT,
            )
        stats.review(accepted, writerId = 1, keywords = listOf(CoffeeChatReviewKeyword.COMFORTABLE), comment = COMMENT)
        stats.review(accepted, writerId = 2, keywords = listOf(CoffeeChatReviewKeyword.WELL_PREPARED), comment = "내가 쓴 후기")
        // 회원 2 가 신청자였던 확정 약속 세 건. 받은 신청이 아니라 응답 통계에는 들지 않는다.
        stats.review(
            stats.appointment(2, 3),
            writerId = 3,
            keywords = listOf(CoffeeChatReviewKeyword.COMFORTABLE, CoffeeChatReviewKeyword.INDUSTRY_INSIGHT),
        )
        stats.review(stats.appointment(2, 5), writerId = 5, keywords = listOf(CoffeeChatReviewKeyword.COMFORTABLE))
        stats.review(stats.appointment(2, 4), writerId = 4, type = CoffeeChatReviewType.NO_SHOW)
    }

    /** 받은 후기의 집계가 공개되지 않았다. 필드는 있고 값이 null 이며 0 으로 채우지 않는다. */
    private fun assertReviewsHidden(data: JsonNode) {
        listOf("reviewKeywords" to "reviewCount", "reviewKeywords" to "writerCount")
            .forEach { (group, field) -> assertTrue(data[group].has(field) && data[group][field].isNull, "$group.$field") }
        assertTrue(data["reviewKeywords"]["keywords"].isArray && data["reviewKeywords"]["keywords"].isEmpty)
    }

    private fun stats(memberId: Long) = "/v1/members/$memberId/profile/business-card/coffee-chat-stats"

    private fun card(memberId: Long) = "/v1/members/$memberId/profile/business-card"

    private fun fields(node: JsonNode): List<String> = node.fieldNames().asSequence().toList()

    private fun data(actions: ResultActions): JsonNode {
        val body = actions.andExpect(status().isOk).andReturn().response.contentAsByteArray
        return mapper.readTree(body)["data"]
    }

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
        CoffeeChatStatsQueryController::class,
        // 접근 규칙이 디퍼 명함 조회와 같은지 비교하려고 함께 올린다.
        BusinessCardQueryController::class,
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
        // EXTERNAL_TOKEN 만 롤링페이퍼 외부인으로 알려 주는 대역이다.
        private val jwtTokenProvider: JwtTokenProvider =
            mock(JwtTokenProvider::class.java).also {
                `when`(it.getSubjectType(EXTERNAL_TOKEN)).thenReturn(SubjectType.EXTERNAL_MEMBER)
            }

        @Bean
        fun coffeeChatStatsTestFixture(): CoffeeChatStatsTestFixture = CoffeeChatStatsTestFixture()

        @Bean
        fun coffeeChatStatsQueryService(fixture: CoffeeChatStatsTestFixture): CoffeeChatStatsQueryService = fixture.service

        @Bean
        fun businessCardQueryService(fixture: CoffeeChatStatsTestFixture): BusinessCardQueryService = fixture.cards.queryService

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
        const val STATS_PATH = "/v1/members/{memberId}/profile/business-card/coffee-chat-stats"
        const val READ_MEMBER = "read:member"
        const val EXTERNAL_TOKEN = "external-member-token"
        const val COMMENT = "포트폴리오 이야기가 큰 도움이 됐어요"
    }
}
