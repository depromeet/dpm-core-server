package core.application.coffeeChat.deeper.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.controller.BusinessCardQueryController
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatDeeperTestFixture
import core.application.support.CoffeeChatDeeperTestFixture.Companion.MONDAY_EVENING
import core.application.support.CoffeeChatDeeperTestFixture.Companion.SUNDAY_LAST_SLOT
import core.application.support.FakeCoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeper
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 커피챗 탐색 API(열어둔 디퍼 목록, 디퍼의 명함과 커피챗 정보)의 경로·권한·JSON 필드·오류 코드·OpenAPI 스펙을 고정한다.
 * 컨트롤러와 서비스, 신청 가능 여부 판정은 실제 구현이고 저장소만 Fake 다.
 * 목록의 대상 조건과 파트 순환 정렬은 CoffeeChatDeeperMySqlIntegrationTest 가 실제 MySQL 에서 검증한다.
 */
@SpringJUnitConfig(CoffeeChatDeeperContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatDeeperContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatDeeperTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.deeper(1, name = "가람", teamNumber = 3, part = MemberPart.SERVER)
        fixture.deeper(
            2,
            name = "나래",
            teamNumber = 5,
            part = MemberPart.DESIGN,
            availableTimes = listOf(MONDAY_EVENING, SUNDAY_LAST_SLOT),
        )
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `커피챗 탐색 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatDeeperQueryController::class.java))
            .containsExactlyInAnyOrder(
                "GET /v1/coffee-chats/deepers hasAuthority('read:member')",
                "GET /v1/coffee-chats/deepers/{memberId} hasAuthority('read:member')",
            )
    }

    @Test
    fun `로그인하지 않으면 401 이다`() {
        // 두 경로 모두 로그인 회원 ID 를 쓰므로 @CurrentMemberId 해석이 권한 검사보다 먼저 실패한다.
        listOf(get(DEEPERS), get("$DEEPERS/2")).forEach {
            mvc.perform(it).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("GLOBAL-401-01"))
        }
        assertThat(fixture.deepers.calls).isEmpty()
        assertThat(fixture.eligibilityChecks).isEmpty()
    }

    @Test
    fun `회원 조회 권한이 없는 토큰은 403 이고 서비스에 닿지 않는다`() {
        // 현재 기수 역할이 없으면 read:member 가 없다(이전 기수만 소속, 승인 대기, 역할 미배정, 활동 정지·종료).
        listOf(emptyArray(), arrayOf("read:session", "create:attendance")).forEach { authorities ->
            listOf(get(DEEPERS), get("$DEEPERS/2")).forEach { request ->
                mvc.perform(authenticated(request, authorities = authorities))
                    .andExpect(status().isForbidden)
                    .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
            }
        }
        assertThat(fixture.deepers.calls).isEmpty()
        assertThat(fixture.eligibilityChecks).isEmpty()
    }

    @Test
    fun `권한이 있어도 호출자가 현재 기수 활동 회원이 아니면 두 API 모두 MEMBER-404-04 다`() {
        // 토큰의 권한은 발급 시점 기준이라, 그 뒤 자격을 잃은 회원은 서비스의 자격 확인에서 걸러진다.
        val lost = fixture.deeper(3)
        fixture.loseEligibility(lost)

        listOf(get(DEEPERS), get("$DEEPERS/2"), get("$DEEPERS/999")).forEach { request ->
            mvc.perform(authenticated(request, actorMemberId = 3))
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("MEMBER-404-04"))
        }
        assertThat(fixture.deepers.calls).isEmpty()
    }

    @Test
    fun `목록은 전체 수와 페이지 정보와 디퍼별 이름 파트 팀 소속을 준다`() {
        fixture.deepers.result =
            CoffeeChatDeeperPage(
                totalCount = 21,
                deepers =
                    listOf(
                        CoffeeChatDeeper(2, "나래", MemberPart.DESIGN, 5, BusinessCardAffiliationType.ENROLLED, "디프만대학교"),
                        CoffeeChatDeeper(7, "다온", null, null, null, null),
                    ),
            )

        val data = data(get(DEEPERS))

        // 값을 주지 않으면 전체·1페이지·20개로 조회한다.
        assertThat(fixture.deepers.calls)
            .containsExactly(FakeCoffeeChatDeeperPersistencePort.Call(fixture.cohortId, MemberId(1), null, offset = 0, limit = 20))
        assertThat(data.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("totalElements", "page", "size", "hasNext", "deepers")
        assertThat(data["totalElements"].asLong()).isEqualTo(21)
        assertThat(data["page"].asInt()).isEqualTo(1)
        assertThat(data["size"].asInt()).isEqualTo(20)
        assertThat(data["hasNext"].asBoolean()).isTrue()
        assertThat(data["deepers"]).hasSize(2)
        val first = data["deepers"][0]
        assertThat(first.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("memberId", "name", "part", "teamNumber", "affiliationType", "affiliationName")
        assertThat(first["memberId"].asLong()).isEqualTo(2)
        assertThat(first["name"].asText()).isEqualTo("나래")
        assertThat(first["part"].asText()).isEqualTo("DESIGN")
        assertThat(first["teamNumber"].asInt()).isEqualTo(5)
        assertThat(first["affiliationType"].asText()).isEqualTo("ENROLLED")
        assertThat(first["affiliationName"].asText()).isEqualTo("디프만대학교")
        // 비어 있는 항목은 필드를 빼지 않고 null 로 준다.
        val second = data["deepers"][1]
        listOf("part", "teamNumber", "affiliationType", "affiliationName").forEach { field ->
            assertThat(second.has(field)).describedAs(field).isTrue()
            assertThat(second[field].isNull).describedAs(field).isTrue()
        }
    }

    @Test
    fun `파트 필터와 페이지 값은 그대로 조회에 쓰이고 대상이 없으면 0 과 빈 배열이다`() {
        val data = data(get("$DEEPERS?part=SERVER&page=3&size=5"), actorMemberId = 2)

        assertThat(fixture.deepers.calls)
            .containsExactly(
                FakeCoffeeChatDeeperPersistencePort.Call(fixture.cohortId, MemberId(2), MemberPart.SERVER, offset = 10, limit = 5),
            )
        assertThat(data["totalElements"].asLong()).isZero()
        assertThat(data["page"].asInt()).isEqualTo(3)
        assertThat(data["size"].asInt()).isEqualTo(5)
        assertThat(data["hasNext"].asBoolean()).isFalse()
        assertThat(data["deepers"].isArray).isTrue()
        assertThat(data["deepers"]).isEmpty()

        // 빈 part 는 전체 조회다.
        data(get("$DEEPERS?part="))
        assertThat(fixture.deepers.calls.last().part).isNull()
    }

    @Test
    fun `잘못된 파트나 페이지 값은 400 이고 조회하지 않는다`() {
        listOf(
            "part=BACKEND",
            "part=UNASSIGNED",
            "page=0",
            "page=-1",
            "page=abc",
            "page=1.5",
            "size=0",
            "size=101",
            "size=many",
            "page=99999999999",
        ).forEach { query ->
            val response = mvc.perform(authenticated(get("$DEEPERS?$query"))).andReturn().response
            assertThat(response.status).describedAs(query).isEqualTo(400)
            assertThat(mapper.readTree(response.contentAsByteArray)["code"].asText()).describedAs(query).isEqualTo("GLOBAL-400-01")
        }
        assertThat(fixture.deepers.calls).isEmpty()
    }

    @Test
    fun `디퍼 상세는 명함과 가능한 시간과 신청 가능 여부를 한 응답에 담는다`() {
        val data = data(get("$DEEPERS/2"))

        assertThat(data.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("businessCard", "availableTimes", "requestEligibility")
        // 명함 부분은 디퍼 명함 조회(#854)의 응답과 같다.
        assertThat(data["businessCard"]).isEqualTo(data(get("/v1/members/2/profile/business-card")))
        assertThat(data["businessCard"]["memberId"].asLong()).isEqualTo(2)
        assertThat(data["businessCard"]["name"].asText()).isEqualTo("나래")
        assertThat(data["businessCard"]["part"].asText()).isEqualTo("DESIGN")
        assertThat(data["businessCard"]["interests"].map { it.asText() }).containsExactly("커피")

        assertThat(data["availableTimes"]).hasSize(2)
        val monday = data["availableTimes"][0]
        assertThat(monday.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("daysOfWeek", "startTime", "endTime", "memo")
        assertThat(monday["daysOfWeek"].map { it.asText() }).containsExactly("MONDAY")
        assertThat(monday["startTime"].asText()).isEqualTo("19:00")
        assertThat(monday["endTime"].asText()).isEqualTo("21:00")
        assertThat(monday["memo"].asText()).isEqualTo("강남역 근처면 좋아요")
        // 하루의 끝은 00:00 이 아니라 24:00 으로 내려간다.
        assertThat(data["availableTimes"][1]["startTime"].asText()).isEqualTo("23:30")
        assertThat(data["availableTimes"][1]["endTime"].asText()).isEqualTo("24:00")

        val eligibility = data["requestEligibility"]
        assertThat(eligibility.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("requestable", "blockReason", "reapplyAvailableAt")
        assertThat(eligibility["requestable"].asBoolean()).isTrue()
        assertThat(eligibility["blockReason"].isNull).isTrue()
        assertThat(eligibility["reapplyAvailableAt"].isNull).isTrue()
    }

    @Test
    fun `신청할 수 없는 이유는 사유 코드로 내려간다`() {
        val closed = fixture.deeper(4, open = false)

        // 본인
        val self = data(get("$DEEPERS/1"))["requestEligibility"]
        assertThat(self["requestable"].asBoolean()).isFalse()
        assertThat(self["blockReason"].asText()).isEqualTo("SELF")
        assertThat(self["reapplyAvailableAt"].isNull).isTrue()

        // 상대가 닫아 둠: 명함은 보이고 가능한 시간은 비운다.
        val closedCard = data(get("$DEEPERS/${closed.value}"))
        assertThat(closedCard["businessCard"]["memberId"].asLong()).isEqualTo(4)
        assertThat(closedCard["availableTimes"]).isEmpty()
        assertThat(closedCard["requestEligibility"]["requestable"].asBoolean()).isFalse()
        assertThat(closedCard["requestEligibility"]["blockReason"].asText()).isEqualTo("TARGET_CLOSED")

        // 내가 닫아 두었어도 열어 둔 상대에게는 신청할 수 있다.
        val fromClosedMember = data(get("$DEEPERS/2"), actorMemberId = 4)["requestEligibility"]
        assertThat(fromClosedMember["requestable"].asBoolean()).isTrue()
    }

    @Test
    fun `명함을 등록하지 않은 호출자도 목록과 상세를 볼 수 있고 신청 가능 여부만 명함 미등록 사유로 막힌다`() {
        fixture.deeper(7, card = false, open = null)

        val list = data(get(DEEPERS), actorMemberId = 7)
        assertThat(list["totalElements"].asLong()).isZero()

        val card = data(get("$DEEPERS/2"), actorMemberId = 7)
        assertThat(card["businessCard"]["memberId"].asLong()).isEqualTo(2)
        assertThat(card["availableTimes"]).hasSize(2)
        assertThat(card["requestEligibility"]["requestable"].asBoolean()).isFalse()
        assertThat(card["requestEligibility"]["blockReason"].asText()).isEqualTo("REQUESTER_BUSINESS_CARD_NOT_REGISTERED")
        assertThat(card["requestEligibility"]["reapplyAvailableAt"].isNull).isTrue()
    }

    @Test
    fun `활성 기수가 없으면 두 API 모두 COHORT-404-1 이고 이전 기수의 목록을 읽지 않는다`() {
        fixture.deactivateAllCohorts()

        listOf(get(DEEPERS), get("$DEEPERS/2"), get("$DEEPERS/1"), get("$DEEPERS/999")).forEach { request ->
            mvc.perform(authenticated(request))
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("COHORT-404-1"))
        }
        assertThat(fixture.deepers.calls).isEmpty()
    }

    @Test
    fun `조회할 수 없는 디퍼와 명함 미등록 디퍼는 디퍼 명함 조회와 같은 응답이다`() {
        val withoutCard = fixture.deeper(5, card = false)
        val suspended = fixture.deeper(6)
        fixture.loseEligibility(suspended)

        mapOf(
            withoutCard.value to "BUSINESS_CARD-404-01",
            suspended.value to "MEMBER-404-04",
            999L to "MEMBER-404-04",
        ).forEach { (memberId, code) ->
            val mine = mvc.perform(authenticated(get("$DEEPERS/$memberId"))).andReturn().response
            val businessCard = mvc.perform(authenticated(get("/v1/members/$memberId/profile/business-card"))).andReturn().response

            assertThat(mine.status).describedAs("memberId=$memberId").isEqualTo(404)
            assertThat(mapper.readTree(mine.contentAsByteArray)["code"].asText()).describedAs("memberId=$memberId").isEqualTo(code)
            assertThat(mapper.readTree(mine.contentAsByteArray)).isEqualTo(mapper.readTree(businessCard.contentAsByteArray))
        }
    }

    @Test
    fun `memberId 가 숫자가 아니거나 범위를 벗어나면 400 이다`() {
        listOf("abc", "1.5", "99999999999999999999").forEach { memberId ->
            mvc.perform(authenticated(get("$DEEPERS/$memberId")))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("GLOBAL-400-01"))
        }
        assertThat(fixture.eligibilityChecks).isEmpty()
    }

    @Test
    fun `OpenAPI 스펙에 경로와 조회 조건과 응답 필드가 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val list = document["paths"][DEEPERS]["get"]
        val card = document["paths"]["$DEEPERS/{memberId}"]["get"]

        listOf(list, card).forEach { operation ->
            assertThat(operation["operationId"].asText()).doesNotContainPattern("-[A-Za-z0-9_]+$")
            listOf("400", "401", "403", "404").forEach { status ->
                assertThat(ref(operation, status)).describedAs(status).isEqualTo("#/components/schemas/CustomResponseVoid")
            }
            // 토큰이 없을 때와 토큰이 유효하지 않을 때의 코드가 다르다. 디퍼 명함 조회 문서와 같은 표기다.
            assertThat(operation["responses"]["401"]["description"].asText()).contains("GLOBAL-401-01", "JWT-401-1")
        }
        assertThat(ref(list, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatDeeperListResponse")
        assertThat(ref(card, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatDeeperCardResponse")

        // 로그인 회원 ID 는 조회 조건으로 드러나지 않는다.
        val listParameters = list["parameters"].associateBy { it["name"].asText() }
        assertThat(listParameters.keys).containsExactlyInAnyOrder("part", "page", "size")
        listParameters.values.forEach { parameter ->
            assertThat(parameter["in"].asText()).isEqualTo("query")
            assertThat(parameter["required"].asBoolean()).isFalse()
        }
        assertThat(listParameters.getValue("part")["schema"]["enum"].map { it.asText() })
            .containsExactlyInAnyOrder("DESIGN", "IOS", "ANDROID", "WEB", "SERVER")
        listOf("page" to 1, "size" to 20).forEach { (name, default) ->
            val schema = listParameters.getValue(name)["schema"]
            assertThat(schema["type"]?.asText()).describedAs("$name: $schema").isEqualTo("integer")
            assertThat(schema["default"]?.asInt()).describedAs("$name: $schema").isEqualTo(default)
        }
        assertThat(listParameters.getValue("size")["description"].asText()).contains("1 ~ 100")
        assertThat(card["parameters"].map { it["name"].asText() to it["in"].asText() }).containsExactly("memberId" to "path")
        assertThat(list["description"].asText()).contains("디자인 → iOS → Android → 웹 → 서버", "두 번 보이거나", "순환이 모두 끝난 뒤")
        assertThat(card["description"].asText()).contains("24:00", "BUSINESS_CARD-404-01", "reapplyAvailableAt")

        val schemas = document["components"]["schemas"]
        assertThat(schemas["CoffeeChatDeeperListResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("totalElements", "page", "size", "hasNext", "deepers")
        assertThat(schemas["CoffeeChatDeeperListResponse"]["properties"]["deepers"]["items"]["\$ref"].asText())
            .endsWith("/CoffeeChatDeeperResponse")
        val deeper = schemas["CoffeeChatDeeperResponse"]["properties"]
        assertThat(deeper.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("memberId", "name", "part", "teamNumber", "affiliationType", "affiliationName")
        assertThat(deeper["part"]["enum"].map { it.asText() })
            .containsExactlyInAnyOrder("WEB", "SERVER", "DESIGN", "IOS", "ANDROID")
        assertThat(deeper["affiliationType"]["enum"].map { it.asText() }).containsExactly("EMPLOYED", "ENROLLED")

        val cardProperties = schemas["CoffeeChatDeeperCardResponse"]["properties"]
        assertThat(cardProperties.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("businessCard", "availableTimes", "requestEligibility")
        assertThat(cardProperties["businessCard"]["\$ref"].asText()).endsWith("/BusinessCardResponse")
        assertThat(cardProperties["availableTimes"]["items"]["\$ref"].asText()).endsWith("/CoffeeChatAvailableTimeResponse")
        assertThat(cardProperties["requestEligibility"]["\$ref"].asText()).endsWith("/CoffeeChatRequestEligibilityResponse")
        val eligibility = schemas["CoffeeChatRequestEligibilityResponse"]["properties"]
        assertThat(eligibility.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("requestable", "blockReason", "reapplyAvailableAt")
        assertThat(eligibility["requestable"]["type"].asText()).isEqualTo("boolean")
        // 지금 서버가 판정하는 사유만 스펙에 있다. 신청 이력에 따른 세 사유는 신청 생성(#858)에서 더해졌다.
        assertThat(eligibility["blockReason"]["enum"].map { it.asText() })
            .containsExactly(
                "SELF",
                "REQUESTER_BUSINESS_CARD_NOT_REGISTERED",
                "TARGET_NOT_ELIGIBLE",
                "TARGET_CLOSED",
                "ALREADY_PENDING_TO_TARGET",
                "REAPPLY_COOLDOWN",
                "SENT_PENDING_LIMIT_REACHED",
            )
        assertThat(eligibility["blockReason"]["description"].asText())
            .contains("REQUESTER_BUSINESS_CARD_NOT_REGISTERED", "TARGET_NOT_ELIGIBLE", "명함")
        assertThat(eligibility["reapplyAvailableAt"]["format"].asText()).isEqualTo("date-time")
    }

    private fun ref(
        operation: JsonNode,
        status: String,
    ): String = operation["responses"][status]["content"]["application/json"]["schema"]["\$ref"].asText()

    private fun data(
        request: MockHttpServletRequestBuilder,
        actorMemberId: Long = 1,
    ): JsonNode {
        val response = mvc.perform(authenticated(request, actorMemberId)).andExpect(status().isOk).andReturn().response
        val body = mapper.readTree(response.contentAsByteArray)
        assertThat(body["code"].asText()).isEqualTo("GLOBAL-200-01")
        return body["data"]
    }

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
        actorMemberId: Long = 1,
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
    @Import(
        CoffeeChatDeeperQueryController::class,
        // 조회할 수 없는 대상의 응답이 디퍼 명함 조회(#854)와 같은지 비교하려고 함께 올린다.
        BusinessCardQueryController::class,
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
        @Bean fun fixture(): CoffeeChatDeeperTestFixture = CoffeeChatDeeperTestFixture()

        @Bean
        fun coffeeChatDeeperQueryService(fixture: CoffeeChatDeeperTestFixture): CoffeeChatDeeperQueryService = fixture.queryService

        @Bean
        fun businessCardQueryService(fixture: CoffeeChatDeeperTestFixture): BusinessCardQueryService = fixture.businessCardQueryService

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
        const val DEEPERS = "/v1/coffee-chats/deepers"
    }
}
