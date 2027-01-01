package core.application.coffeeChat.setting.presentation.controller

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatSettingTestFixture
import core.domain.member.vo.MemberId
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
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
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
 * 커피챗 설정 API 의 경로·권한·JSON 필드 이름·오류 코드·OpenAPI 스펙이 의도와 다르게 바뀌는 것을 막는다.
 * 저장소만 Fake 이고 컨트롤러와 서비스는 실제 구현을 쓴다.
 */
@SpringJUnitConfig(CoffeeChatSettingContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class CoffeeChatSettingContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatSettingTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.reset()
        fixture.addMember(1L)
        fixture.addMember(2L)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `커피챗 설정 API 경로와 권한은 고정이다`() {
        assertThat(
            endpoints(
                CoffeeChatSettingQueryController::class.java,
                CoffeeChatSettingCommandController::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "GET /v1/coffee-chats/me/setting hasAuthority('read:member')",
            "PATCH /v1/coffee-chats/me/setting/open hasAuthority('read:member')",
            "PUT /v1/coffee-chats/me/setting/available-times hasAuthority('read:member')",
        )
    }

    @Test
    fun `로그인하지 않으면 어떤 설정 API 도 쓸 수 없다`() {
        listOf(
            get(SETTING),
            json(patch(OPEN), """{"isOpen":false}"""),
            json(put(AVAILABLE_TIMES), """{"availableTimes":[]}"""),
        ).forEach { request ->
            assertThat(mvc.perform(request).andReturn().response.status).isIn(401, 403)
        }
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `회원 조회 권한이 없는 토큰은 403 이고 서비스에 닿지 않는다`() {
        // 현재 기수 역할이 없으면 read:member 가 없다(승인 대기, 역할 미배정, 활동 정지·종료, 이전 기수만 소속).
        listOf(emptyArray(), arrayOf("read:session", "create:attendance")).forEach { authorities ->
            listOf(
                get(SETTING),
                json(patch(OPEN), """{"isOpen":false}"""),
                json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":true}"""),
            ).forEach { request ->
                mvc.perform(authenticated(request, authorities = authorities))
                    .andExpect(status().isForbidden)
                    .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
            }
        }
        assertThat(fixture.events).isEmpty()
        assertThat(fixture.stored(MemberId(1L))).isNull()
    }

    @Test
    fun `권한이 있어도 현재 기수 활동 회원이 아니면 조회와 변경 모두 MEMBER-404-04 다`() {
        // 토큰의 권한은 발급 시점 기준이라, 그 뒤 자격을 잃은 회원은 서비스의 자격 확인에서 걸러진다.
        fixture.addMember(3L, activeInCohort = null)

        listOf(
            get(SETTING),
            json(patch(OPEN), """{"isOpen":false}"""),
            json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":true}"""),
        ).forEach { request ->
            mvc.perform(authenticated(request, actorMemberId = 3))
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("MEMBER-404-04"))
        }
        assertThat(fixture.stored(MemberId(3L))).isNull()
    }

    @Test
    fun `활성 기수가 없으면 조회와 변경 모두 COHORT-404-1 이고 이전 기수에 설정을 만들지 않는다`() {
        // 기수 행은 남아 있고 활성 기수만 없는 기간. 회원의 이전 기수 활동 자격은 그대로 남아 있다.
        fixture.deactivateAllCohorts(latest = CoffeeChatSettingTestFixture.COHORT)

        listOf(
            get(SETTING),
            json(patch(OPEN), """{"isOpen":false}"""),
            json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":true}"""),
        ).forEach { request ->
            mvc.perform(authenticated(request))
                .andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("COHORT-404-1"))
        }
        assertThat(fixture.stored(MemberId(1L), CoffeeChatSettingTestFixture.COHORT)).isNull()
    }

    @Test
    fun `명함이 없으면 열기 요청은 409 COFFEE_CHAT_SETTING-409-02 이고 가능한 시간 저장과 조회와 닫기는 된다`() {
        fixture.addMember(3L, card = false)

        mvc.perform(authenticated(get(SETTING), actorMemberId = 3)).andExpect(status().isOk)
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE]}"""), actorMemberId = 3))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(false))
            .andExpect(jsonPath("$.data.availableTimes.length()").value(1))

        listOf(
            json(patch(OPEN), """{"isOpen":true}"""),
            // 가능한 시간 교체와 함께 여는 요청. 거절되면 가능한 시간도 바뀌지 않는다.
            json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE,$SATURDAY_LINE],"isOpen":true}"""),
        ).forEach { request ->
            mvc.perform(authenticated(request, actorMemberId = 3))
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.code").value("COFFEE_CHAT_SETTING-409-02"))
        }
        val stored = fixture.stored(MemberId(3L))!!
        assertThat(stored.isOpen).isFalse()
        assertThat(stored.availableTimes).hasSize(1)

        mvc.perform(authenticated(json(patch(OPEN), """{"isOpen":false}"""), actorMemberId = 3))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(false))
    }

    @Test
    fun `설정이 없는 회원의 첫 조회는 닫힘과 빈 목록이다`() {
        mvc.perform(authenticated(get(SETTING)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.code").value("GLOBAL-200-01"))
            .andExpect(jsonPath("$.data.isOpen").value(false))
            .andExpect(jsonPath("$.data.availableTimes").isEmpty)
            .andExpect(jsonPath("$.data.open").doesNotExist())
    }

    @Test
    fun `가능한 시간 등록과 열기를 함께 저장하고 조회 응답에서 한 줄 단위로 복원한다`() {
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), FIRST_SAVE_BODY)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(true))
            .andExpect(jsonPath("$.data.autoClosed").value(false))
            .andExpect(jsonPath("$.data.availableTimes.length()").value(2))

        mvc.perform(authenticated(get(SETTING)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(true))
            .andExpect(jsonPath("$.data.availableTimes[0].daysOfWeek[0]").value("MONDAY"))
            .andExpect(jsonPath("$.data.availableTimes[0].daysOfWeek[1]").value("WEDNESDAY"))
            .andExpect(jsonPath("$.data.availableTimes[0].startTime").value("19:00"))
            .andExpect(jsonPath("$.data.availableTimes[0].endTime").value("21:30"))
            .andExpect(jsonPath("$.data.availableTimes[0].memo").value("강남역 근처면 좋아요"))
            .andExpect(jsonPath("$.data.availableTimes[1].daysOfWeek[0]").value("SATURDAY"))
            .andExpect(jsonPath("$.data.availableTimes[1].memo").doesNotExist())
    }

    @Test
    fun `가능한 시간이 없으면 열기 요청은 409 이고 등록한 뒤에는 열고 닫을 수 있다`() {
        mvc.perform(authenticated(json(patch(OPEN), """{"isOpen":true}""")))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COFFEE_CHAT_SETTING-409-01"))

        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE]}""")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(false))
        mvc.perform(authenticated(json(patch(OPEN), """{"isOpen":true}""")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(true))
            .andExpect(jsonPath("$.data.availableTimes.length()").value(1))
        mvc.perform(authenticated(json(patch(OPEN), """{"isOpen":false}""")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(false))
    }

    @Test
    fun `마지막 가능한 시간을 지우면 자동으로 닫힌 사실이 응답에 드러난다`() {
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":true}""")))
            .andExpect(status().isOk)

        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[]}""")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(false))
            .andExpect(jsonPath("$.data.autoClosed").value(true))
            .andExpect(jsonPath("$.data.availableTimes").isEmpty)
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[],"isOpen":true}""")))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COFFEE_CHAT_SETTING-409-01"))
    }

    @Test
    fun `가능한 시간 입력 오류는 종류별 오류 코드로 응답한다`() {
        mapOf(
            """{"daysOfWeek":["MONDAY"],"startTime":"7시","endTime":"21:00"}""" to "COFFEE_CHAT_SETTING-400-01",
            """{"daysOfWeek":["MONDAY"],"startTime":"24:00","endTime":"24:00"}""" to "COFFEE_CHAT_SETTING-400-01",
            """{"daysOfWeek":["MONDAY"],"startTime":"19:00","endTime":"24:30"}""" to "COFFEE_CHAT_SETTING-400-01",
            """{"daysOfWeek":["MONDAY"],"startTime":"19:10","endTime":"21:00"}""" to "COFFEE_CHAT_SETTING-400-02",
            """{"daysOfWeek":[],"startTime":"19:00","endTime":"21:00"}""" to "COFFEE_CHAT_SETTING-400-03",
            """{"daysOfWeek":["MONDAY","MONDAY"],"startTime":"19:00","endTime":"21:00"}""" to "COFFEE_CHAT_SETTING-400-04",
            """{"daysOfWeek":["MONDAY"],"startTime":"21:00","endTime":"19:00"}""" to "COFFEE_CHAT_SETTING-400-05",
            """{"daysOfWeek":["MONDAY"],"startTime":"22:00","endTime":"02:00"}""" to "COFFEE_CHAT_SETTING-400-05",
            """$MONDAY_LINE,{"daysOfWeek":["SUNDAY","MONDAY"],"startTime":"20:30","endTime":"22:00"}""" to "COFFEE_CHAT_SETTING-400-06",
            """{"daysOfWeek":["MONDAY"],"startTime":"19:00","endTime":"21:00","memo":"${"가".repeat(256)}"}""" to "COFFEE_CHAT_SETTING-400-07",
        ).forEach { (lines, code) ->
            mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$lines]}""")))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value(code))
        }
        mvc.perform(authenticated(get(SETTING))).andExpect(jsonPath("$.data.availableTimes").isEmpty)
    }

    @Test
    fun `끝 시각 24시는 요청과 응답에서 24 00 으로 오간다`() {
        val body = """{"availableTimes":[{"daysOfWeek":["SUNDAY"],"startTime":"23:30","endTime":"24:00"}],"isOpen":true}"""

        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), body)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.availableTimes[0].startTime").value("23:30"))
            .andExpect(jsonPath("$.data.availableTimes[0].endTime").value("24:00"))
        mvc.perform(authenticated(get(SETTING)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.availableTimes[0].endTime").value("24:00"))
    }

    @Test
    fun `isOpen 은 JSON boolean 만 받고 숫자나 문자열은 상태를 바꾸지 못한다`() {
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":false}""")))
            .andExpect(status().isOk)
        fixture.events.clear()

        listOf("1", "0", "\"true\"", "\"false\"", "\"\"", "1.0", "[true]", "{}").forEach { value ->
            listOf(
                json(patch(OPEN), """{"isOpen":$value}"""),
                json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":$value}"""),
                json(put(AVAILABLE_TIMES), """{"availableTimes":[],"isOpen":$value}"""),
            ).forEach { request ->
                val response = mvc.perform(authenticated(request)).andReturn().response
                assertThat(response.status).describedAs("isOpen=$value").isEqualTo(400)
                assertThat(mapper.readTree(response.contentAsString)["code"].asText())
                    .describedAs("isOpen=$value")
                    .isEqualTo("GLOBAL-400-01")
            }
        }

        // 본문을 읽는 단계에서 거절되므로 서비스에 닿지 않고 저장된 설정도 그대로다.
        assertThat(fixture.events).isEmpty()
        val stored = fixture.stored(MemberId(1L))!!
        assertThat(stored.isOpen).isFalse()
        assertThat(stored.availableTimes).hasSize(1)

        // JSON boolean 과 null(생략과 같음)은 그대로 받는다.
        mvc.perform(authenticated(json(patch(OPEN), """{"isOpen":true}"""))).andExpect(status().isOk)
        mvc.perform(authenticated(json(put(AVAILABLE_TIMES), """{"availableTimes":[$MONDAY_LINE],"isOpen":null}""")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.isOpen").value(true))
    }

    @Test
    fun `필수 값이 없거나 형식이 틀린 요청은 400 이다`() {
        listOf("""{}""", """{"isOpen":null}""", """{"isOpen":"열기"}""").forEach { body ->
            val response = mvc.perform(authenticated(json(patch(OPEN), body))).andReturn().response
            assertThat(response.status).describedAs(body).isEqualTo(400)
        }
        listOf(
            """{}""",
            """{"availableTimes":null}""",
            """{"availableTimes":[null]}""",
            """{"availableTimes":[{"startTime":"19:00","endTime":"21:00"}]}""",
            """{"availableTimes":[{"daysOfWeek":["MONDAY"],"endTime":"21:00"}]}""",
            """{"availableTimes":[{"daysOfWeek":["MONDAY"],"startTime":"19:00"}]}""",
            """{"availableTimes":[{"daysOfWeek":["FUNDAY"],"startTime":"19:00","endTime":"21:00"}]}""",
            """{"availableTimes":[{"daysOfWeek":[null],"startTime":"19:00","endTime":"21:00"}]}""",
        ).forEach { body ->
            val response = mvc.perform(authenticated(json(put(AVAILABLE_TIMES), body))).andReturn().response
            assertThat(response.status).describedAs(body).isEqualTo(400)
            assertThat(mapper.readTree(response.contentAsString)["code"].asText()).describedAs(body).isEqualTo("GLOBAL-400-01")
        }
        assertThat(fixture.events.filter { it.startsWith("save") }).isEmpty()
    }

    @Test
    fun `요청에 다른 회원 ID 가 있어도 로그인한 본인의 설정만 바뀐다`() {
        mvc.perform(
            authenticated(
                json(put(AVAILABLE_TIMES), """{"memberId":2,"availableTimes":[$MONDAY_LINE],"isOpen":true}"""),
                actorMemberId = 1,
            ),
        ).andExpect(status().isOk)

        mvc.perform(authenticated(get(SETTING), actorMemberId = 2))
            .andExpect(jsonPath("$.data.isOpen").value(false))
            .andExpect(jsonPath("$.data.availableTimes").isEmpty)
        assertThat(fixture.stored(MemberId(2L))).isNull()
        assertThat(fixture.stored(MemberId(1L))!!.isOpen).isTrue()
    }

    @Test
    fun `OpenAPI 스펙에 경로와 필드 이름 요일 enum 이 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val paths = document["paths"]
        val operations =
            mapOf(
                SETTING to "get",
                OPEN to "patch",
                AVAILABLE_TIMES to "put",
            ).mapValues { (path, method) -> paths[path][method] }

        operations.values.forEach { operation ->
            assertThat(operation["operationId"].asText()).doesNotContainPattern("-[A-Za-z0-9_]+$")
            assertThat(operation.path("parameters").isMissingNode).isTrue()
            operation["responses"].fieldNames().forEach { status ->
                val schema = operation["responses"][status]["content"]["application/json"]["schema"]
                assertThat(schema.isEmpty).describedAs("$status 응답 schema").isFalse()
            }
        }
        assertThat(ref(operations.getValue(SETTING), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatSettingResponse")
        assertThat(ref(operations.getValue(OPEN), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatSettingResponse")
        assertThat(ref(operations.getValue(AVAILABLE_TIMES), "200"))
            .isEqualTo("#/components/schemas/CustomResponseCoffeeChatAvailableTimesReplaceResponse")
        listOf("400", "401", "403", "404", "409").forEach { status ->
            assertThat(ref(operations.getValue(AVAILABLE_TIMES), status)).isEqualTo("#/components/schemas/CustomResponseVoid")
            assertThat(ref(operations.getValue(OPEN), status)).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        listOf("401", "403", "404").forEach { status ->
            assertThat(ref(operations.getValue(SETTING), status)).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        assertThat(operations.getValue(AVAILABLE_TIMES)["description"].asText()).contains("24:00")
        // 회원으로 해석되지 않는 토큰(탈퇴·삭제된 계정 등)은 컨트롤러에 닿기 전에 인증 필터에서 401 로 끝난다.
        // 다만 계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 인증되므로, 문서가 탈퇴·삭제 계정을 일률적으로 401·403·404 로 안내하지 않게 한다.
        operations.forEach { (path, operation) ->
            val description = operation["description"].asText()
            assertThat(description)
                .describedAs("$path 설명")
                .contains("인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)은 인증 단계에서 401")
                .contains("계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리")
                .doesNotContain("탈퇴 회원은 403", "탈퇴·삭제된 계정의 토큰은")
            assertThat(operation["responses"]["401"]["description"].asText())
                .describedAs("$path 401")
                .contains("인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)")
                .contains("계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리")
        }

        val schemas = document["components"]["schemas"]
        assertThat(schemas["CoffeeChatSettingResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("isOpen", "availableTimes")
        assertThat(schemas["CoffeeChatAvailableTimesReplaceResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("isOpen", "autoClosed", "availableTimes")
        assertThat(schemas["CoffeeChatOpenUpdateRequest"]["properties"].fieldNames().asSequence().toList())
            .containsExactly("isOpen")
        assertThat(schemas["CoffeeChatAvailableTimesReplaceRequest"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("availableTimes", "isOpen")
        listOf("CoffeeChatAvailableTimeRequest", "CoffeeChatAvailableTimeResponse").forEach { name ->
            val properties = schemas[name]["properties"]
            assertThat(properties.fieldNames().asSequence().toList())
                .containsExactlyInAnyOrder("daysOfWeek", "startTime", "endTime", "memo")
            assertThat(properties["daysOfWeek"]["items"]["enum"].map { it.asText() })
                .containsExactly("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")
            assertThat(properties["startTime"]["type"].asText()).isEqualTo("string")
        }
        // 엄격한 Boolean 역직렬화를 붙여도 스펙의 타입은 boolean 이다.
        listOf("CoffeeChatOpenUpdateRequest", "CoffeeChatAvailableTimesReplaceRequest").forEach { name ->
            assertThat(schemas[name]["properties"]["isOpen"]["type"].asText()).isEqualTo("boolean")
        }
        listOf(
            "CoffeeChatSettingResponse",
            "CoffeeChatAvailableTimesReplaceResponse",
            "CoffeeChatOpenUpdateRequest",
            "CoffeeChatAvailableTimesReplaceRequest",
        ).forEach { name ->
            assertThat(schemas[name]["properties"]["isOpen"].path("description").asText()).describedAs(name).isNotBlank()
        }
        assertThat(schemas["CoffeeChatAvailableTimesReplaceRequest"]["properties"]["isOpen"].path("nullable").asBoolean(false)).isTrue()
        assertThat(schemas["CoffeeChatAvailableTimesReplaceResponse"]["properties"]["autoClosed"]["description"].asText())
            .contains("생략", "null", "false")
    }

    private fun ref(
        operation: com.fasterxml.jackson.databind.JsonNode,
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

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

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
        CoffeeChatSettingQueryController::class,
        CoffeeChatSettingCommandController::class,
        GlobalExceptionHandler::class,
        SwaggerConfig::class,
        SwaggerConvertersConfig::class,
        OperationIdCustomizer::class,
        SpringDocConfiguration::class,
        SpringDocConfigProperties::class,
        SpringDocWebMvcConfiguration::class,
        // 운영에서는 자동 설정으로 켜진다. 없으면 Kotlin 의 isOpen 이 스펙에서만 open 으로 바뀌어 실제 JSON 과 어긋난다.
        // SpringDocConfiguration 이 먼저 등록돼 있어야 조건을 통과하므로 그 뒤에 둔다.
        SpringDocJacksonKotlinModuleConfiguration::class,
    )
    @ImportAutoConfiguration(JacksonAutoConfiguration::class)
    class Config : WebMvcConfigurer {
        @Bean fun fixture(): CoffeeChatSettingTestFixture = CoffeeChatSettingTestFixture()

        @Bean
        fun commandService(fixture: CoffeeChatSettingTestFixture): CoffeeChatSettingCommandService = fixture.commandService

        @Bean
        fun queryService(fixture: CoffeeChatSettingTestFixture): CoffeeChatSettingQueryService = fixture.queryService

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
        const val SETTING = "/v1/coffee-chats/me/setting"
        const val OPEN = "/v1/coffee-chats/me/setting/open"
        const val AVAILABLE_TIMES = "/v1/coffee-chats/me/setting/available-times"
        const val MONDAY_LINE = """{"daysOfWeek":["MONDAY"],"startTime":"19:00","endTime":"21:00"}"""
        const val SATURDAY_LINE = """{"daysOfWeek":["SATURDAY"],"startTime":"10:00","endTime":"12:00"}"""
        const val FIRST_SAVE_BODY =
            """{"availableTimes":[""" +
                """{"daysOfWeek":["WEDNESDAY","MONDAY"],"startTime":"19:00","endTime":"21:30","memo":"강남역 근처면 좋아요"},""" +
                """{"daysOfWeek":["SATURDAY"],"startTime":"10:00","endTime":"12:00"}],"isOpen":true}"""
    }
}
