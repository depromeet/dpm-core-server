package core.application.coffeeChat.talkMenu.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.COHORT
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.DESIGN_CONTENTS
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.ORGANIZER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.PREVIOUS_COHORT
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.RECEIVER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.REQUESTER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.STRANGER
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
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
import org.springframework.context.annotation.EnableAspectJAutoProxy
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
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.test.context.web.WebAppConfiguration
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 커피챗 토크 메뉴 API(약속의 메뉴판 조회, 선택·해제, 운영진의 세트 조회·등록)의 경로·권한·JSON 필드 이름·오류 코드·
 * OpenAPI 스펙이 의도와 다르게 바뀌는 것을 막는다. 컨트롤러와 서비스는 실제 구현이고 저장소만 Fake 다.
 * 응답에 상대의 선택이나 이벤트 응모에 관한 필드가 없는지도 필드 이름으로 고정한다.
 */
@SpringJUnitConfig(CoffeeChatTalkMenuContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatTalkMenuContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatTalkMenuTestFixture

    private lateinit var mvc: MockMvc
    private var requestId = 0L
    private lateinit var menuIds: List<Long>

    @BeforeEach
    fun setup() {
        menuIds = fixture.seedMenus().map { it.id.value }
        requestId = fixture.appointment().value
        fixture.requests.deeper(STRANGER)
        fixture.organizer(ORGANIZER)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `토크 메뉴 API 경로와 권한은 고정이다`() {
        assertThat(
            endpoints(
                CoffeeChatTalkMenuQueryController::class.java,
                CoffeeChatTalkMenuCommandController::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "GET /v1/coffee-chats/requests/{requestId}/talk-menus hasAuthority('read:member')",
            "PUT /v1/coffee-chats/requests/{requestId}/talk-menus/{menuId} hasAuthority('read:member')",
            "GET /v1/coffee-chats/talk-menus/management hasAuthority('update:member')",
            "PUT /v1/coffee-chats/talk-menus/management hasAuthority('update:member')",
        )
    }

    // ---------- 인증·권한 ----------

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 아무것도 바뀌지 않는다`() {
        val before = fixture.events.size

        memberCalls().forEach { (label, call) ->
            expect(call(), 401, "GLOBAL-401-01", label)
            // 현재 기수 역할이 없으면 read:member 가 없다.
            expect(authenticated(call(), REQUESTER, arrayOf("read:session")), 403, "GLOBAL-403-01", label)
            expect(authenticated(call(), REQUESTER, emptyArray()), 403, "GLOBAL-403-01", label)
            // 운영 권한만으로는 참여자 API 를 쓸 수 없다.
            expect(authenticated(call(), REQUESTER, arrayOf("update:member")), 403, "GLOBAL-403-01", label)
        }
        managementCalls().forEach { (label, call) ->
            expect(call(), 401, "GLOBAL-401-01", label)
            // 디퍼는 read:member 만 있다.
            expect(authenticated(call(), ORGANIZER, arrayOf("read:member")), 403, "GLOBAL-403-01", label)
            expect(authenticated(call(), ORGANIZER, emptyArray()), 403, "GLOBAL-403-01", label)
        }

        assertThat(fixture.events.drop(before)).isEmpty()
        assertThat(fixture.selections.all()).isEmpty()
        assertThat(fixture.menus.all().map { it.content }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
    }

    @Test
    fun `요청 권한이 있어도 현재 기수 운영진이 아니면 관리 API 는 같은 403 이다`() {
        // 토큰의 권한 계산과 서비스 사이에 활성 기수가 바뀐 경우 등. 서비스가 한 번 더 확인한다.
        fixture.stubRole(11, COHORT, RoleType.Deeper)
        fixture.stubRole(12, PREVIOUS_COHORT, RoleType.Organizer)

        managementCalls().forEach { (label, call) ->
            listOf(11L, 12L, 13L).forEach { memberId ->
                val denied = mvc.perform(authenticated(call(), memberId, MANAGER)).andReturn().response
                val unauthorized = mvc.perform(authenticated(call(), memberId, MEMBER)).andReturn().response

                assertThat(denied.status).describedAs("$label $memberId").isEqualTo(403)
                assertThat(denied.contentAsString).describedAs(label).isEqualTo(unauthorized.contentAsString)
            }
        }
        assertThat(fixture.menus.all().map { it.content }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
    }

    // ---------- 당사자 ----------

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 조회와 선택에서 같은 404 응답이다`() {
        memberCalls().zip(memberCalls(requestId = 999)).forEach { (existing, missing) ->
            val asStranger = mvc.perform(authenticated(existing.second(), STRANGER)).andReturn().response
            val notExists = mvc.perform(authenticated(missing.second(), REQUESTER)).andReturn().response

            assertThat(asStranger.status).describedAs(existing.first).isEqualTo(404)
            assertThat(mapper.readTree(asStranger.contentAsByteArray)["code"].asText())
                .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
            // 신청이 있는지 드러나지 않게 응답 본문이 완전히 같다.
            assertThat(asStranger.contentAsString).describedAs(existing.first).isEqualTo(notExists.contentAsString)
            assertThat(asStranger.contentAsString).doesNotContain("메뉴1")
        }
        // 운영 권한이 있어도 당사자가 아니면 같다.
        expect(authenticated(get(board()), ORGANIZER, MANAGER), 404, "COFFEE_CHAT_REQUEST-404-02")
        expect(authenticated(select(menuIds[0], true), ORGANIZER, MANAGER), 404, "COFFEE_CHAT_REQUEST-404-02")

        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `경로의 ID 가 숫자가 아니면 400 이다`() {
        listOf(
            get("$REQUESTS/abc/talk-menus"),
            json(put("$REQUESTS/abc/talk-menus/${menuIds[0]}"), """{"selected":true}"""),
            json(put("$REQUESTS/$requestId/talk-menus/abc"), """{"selected":true}"""),
            json(put("$REQUESTS/$requestId/talk-menus/1.5"), """{"selected":true}"""),
        ).forEach { call -> expect(authenticated(call, REQUESTER), 400, "GLOBAL-400-01") }
        assertThat(fixture.selections.all()).isEmpty()
    }

    // ---------- 메뉴판 조회 ----------

    @Test
    fun `메뉴판 응답에는 약속된 필드만 있고 내 선택만 담긴다`() {
        fixture.selectionService.changeSelection(member(RECEIVER), request(), menu(1), true)
        fixture.selectionService.changeSelection(member(RECEIVER), request(), menu(2), true)
        fixture.selectionService.changeSelection(member(REQUESTER), request(), menu(0), true)

        val board = data(authenticated(get(board()), REQUESTER), 200)

        assertThat(fields(board)).containsExactlyInAnyOrder(*BOARD_FIELDS.toTypedArray())
        assertThat(board["requestId"].asLong()).isEqualTo(requestId)
        assertThat(board["menus"]).hasSize(9)
        board["menus"].forEach { assertThat(fields(it)).containsExactlyInAnyOrder(*BOARD_ITEM_FIELDS.toTypedArray()) }
        assertThat(board["menus"].map { it["menuId"].asLong() }).containsExactlyElementsOf(menuIds)
        assertThat(board["menus"].map { it["displayOrder"].asInt() }).containsExactlyElementsOf(1..9)
        assertThat(board["menus"].map { it["content"].asText() }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
        assertThat(board["menus"].map { it["selected"].isBoolean }).containsOnly(true)
        // 상대가 고른 2, 3번째는 내 응답에 선택으로 나오지 않는다.
        assertThat(board["menus"].filter { it["selected"].asBoolean() }.map { it["menuId"].asLong() })
            .containsExactly(menuIds[0])
        assertThat(board["selectedCount"].asInt()).isEqualTo(1)
        assertThat(board["totalCount"].asInt()).isEqualTo(9)
        assertThat(board["completed"].isBoolean).isTrue()
        assertThat(board["completed"].asBoolean()).isFalse()
    }

    @Test
    fun `확정되지 않은 신청은 조회와 선택 모두 409 다`() {
        val pending = fixture.appointment(status = CoffeeChatRequestStatus.PENDING).value

        memberCalls(requestId = pending).forEach { (label, call) ->
            expect(authenticated(call(), REQUESTER), 409, "COFFEE_CHAT_TALK_MENU-409-01", label)
        }
        assertThat(fixture.selections.all()).isEmpty()
    }

    // ---------- 선택·해제 ----------

    @Test
    fun `선택과 해제는 200 과 바뀐 내 메뉴판을 돌려주고 같은 요청을 반복해도 결과가 같다`() {
        val selected = data(authenticated(select(menuIds[3], true), REQUESTER), 200)
        val again = data(authenticated(select(menuIds[3], true), REQUESTER), 200)

        assertThat(fields(selected)).containsExactlyInAnyOrder(*BOARD_FIELDS.toTypedArray())
        assertThat(selected["menus"].filter { it["selected"].asBoolean() }.map { it["menuId"].asLong() })
            .containsExactly(menuIds[3])
        assertThat(selected["selectedCount"].asInt()).isEqualTo(1)
        assertThat(again).isEqualTo(selected)
        // 선택의 응답은 조회의 응답과 같은 모양, 같은 값이다.
        assertThat(data(authenticated(get(board()), REQUESTER), 200)).isEqualTo(selected)
        assertThat(fixture.selections.all()).hasSize(1)

        val deselected = data(authenticated(select(menuIds[3], false), REQUESTER), 200)
        val deselectedAgain = data(authenticated(select(menuIds[3], false), REQUESTER), 200)

        assertThat(deselected["selectedCount"].asInt()).isZero()
        assertThat(deselected["menus"].map { it["selected"].asBoolean() }).containsOnly(false)
        assertThat(deselectedAgain).isEqualTo(deselected)
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `9개를 모두 고르면 completed 가 true 다`() {
        val boards = menuIds.map { data(authenticated(select(it, true), RECEIVER), 200) }

        assertThat(boards.map { it["completed"].asBoolean() }).containsExactlyElementsOf(List(8) { false } + true)
        assertThat(boards.last()["selectedCount"].asInt()).isEqualTo(9)
        assertThat(data(authenticated(get(board()), REQUESTER), 200)["completed"].asBoolean()).isFalse()
    }

    @Test
    fun `선택 요청의 selected 는 JSON boolean 만 받는다`() {
        listOf(
            "",
            "{}",
            """{"selected":null}""",
            """{"selected":"true"}""",
            """{"selected":"false"}""",
            """{"selected":1}""",
            """{"selected":0}""",
            """{"selected":[true]}""",
            """{"selected":""",
        ).forEach { body ->
            expect(authenticated(json(put(selection(menuIds[0])), body), REQUESTER), 400, "GLOBAL-400-01", body)
        }
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `이 약속에서 고를 수 없는 메뉴는 404-01 이다`() {
        val otherCohortMenu = fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴").first().id.value

        listOf(9_999L, otherCohortMenu).forEach { menuId ->
            expect(authenticated(select(menuId, true), REQUESTER), 404, "COFFEE_CHAT_TALK_MENU-404-01")
            expect(authenticated(select(menuId, false), REQUESTER), 404, "COFFEE_CHAT_TALK_MENU-404-01")
        }
        assertThat(fixture.selections.all()).isEmpty()
    }

    // ---------- 운영진 관리 ----------

    @Test
    fun `세트를 등록하면 200 과 새 세트를 돌려주고 관리 조회도 같은 본문이다`() {
        val replaced = data(authenticated(replace(DESIGN_CONTENTS), ORGANIZER, MANAGER), 200)

        assertThat(fields(replaced)).containsExactlyInAnyOrder(*SET_FIELDS.toTypedArray())
        assertThat(replaced["cohortId"].asLong()).isEqualTo(COHORT.value)
        assertThat(replaced["requiredCount"].asInt()).isEqualTo(9)
        assertThat(replaced["menus"]).hasSize(9)
        replaced["menus"].forEach { assertThat(fields(it)).containsExactlyInAnyOrder(*SET_ITEM_FIELDS.toTypedArray()) }
        assertThat(replaced["menus"].map { it["content"].asText() }).containsExactlyElementsOf(DESIGN_CONTENTS)
        assertThat(replaced["menus"].map { it["displayOrder"].asInt() }).containsExactlyElementsOf(1..9)
        assertThat(replaced["menus"].map { it["menuId"].asLong() }).doesNotContainAnyElementsOf(menuIds)
        assertThat(data(authenticated(get(MANAGEMENT), ORGANIZER, MANAGER), 200)).isEqualTo(replaced)
        // 같은 세트를 다시 보내도 같은 응답이다.
        assertThat(data(authenticated(replace(DESIGN_CONTENTS), ORGANIZER, MANAGER), 200)).isEqualTo(replaced)
    }

    @Test
    fun `세트를 바꾸면 참여자의 메뉴판에 새 세트가 내려간다`() {
        data(authenticated(select(menuIds[0], true), REQUESTER), 200)

        data(authenticated(replace(listOf("새 메뉴") + (2..9).map { "메뉴$it" }), ORGANIZER, MANAGER), 200)

        val board = data(authenticated(get(board()), REQUESTER), 200)
        assertThat(board["menus"].first()["content"].asText()).isEqualTo("새 메뉴")
        assertThat(board["menus"].first()["selected"].asBoolean()).isFalse()
        assertThat(board["menus"].drop(1).map { it["menuId"].asLong() }).containsExactlyElementsOf(menuIds.drop(1))
        assertThat(board["selectedCount"].asInt()).isZero()
        // 내려간 메뉴는 더 고를 수 없지만 고른 기록은 남아 있다.
        expect(authenticated(select(menuIds[0], false), REQUESTER), 404, "COFFEE_CHAT_TALK_MENU-404-01")
        assertThat(fixture.selections.all()).hasSize(1)
    }

    @Test
    fun `세트 등록 요청의 형식 오류는 400-01 공통 코드다`() {
        listOf(
            "",
            "{}",
            """{"menus":null}""",
            """{"menus":"온 이유"}""",
            """{"menus":[null,null,null,null,null,null,null,null,null]}""",
            """{"menus":[{},{},{},{},{},{},{},{},{}]}""",
            """{"menus":[{"content":null},{"content":"2"},{"content":"3"},{"content":"4"},{"content":"5"},""" +
                """{"content":"6"},{"content":"7"},{"content":"8"},{"content":"9"}]}""",
            """{"menus":[{"content":["1"]}]}""",
        ).forEach { body ->
            expect(authenticated(json(put(MANAGEMENT), body), ORGANIZER, MANAGER), 400, "GLOBAL-400-01", body)
        }
        assertThat(fixture.menus.all()).hasSize(9)
    }

    @Test
    fun `세트 등록 요청의 내용 오류는 종류별 오류 코드로 응답한다`() {
        val nine = (1..9).map { "새 메뉴$it" }

        expect(authenticated(replace(nine.take(8)), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-01")
        expect(authenticated(replace(nine + "열 번째"), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-01")
        expect(authenticated(replace(emptyList()), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-01")
        expect(authenticated(replace(nine.dropLast(1) + "  "), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-02")
        expect(
            authenticated(replace(nine.dropLast(1) + "가".repeat(101)), ORGANIZER, MANAGER),
            400,
            "COFFEE_CHAT_TALK_MENU-400-02",
        )
        expect(authenticated(replace(nine.dropLast(1) + "두\\n줄"), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-02")
        expect(authenticated(replace(nine.dropLast(1) + "새 메뉴1"), ORGANIZER, MANAGER), 400, "COFFEE_CHAT_TALK_MENU-400-03")

        assertThat(fixture.menus.all().map { it.content }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
    }

    @Test
    fun `활성 기수가 없으면 권한 검사를 통과한 운영진에게 관리 API 는 404 이고 권한이 없으면 403 이다`() {
        // 활성 기수가 없을 때 누가 권한 검사를 통과하는지는 실제 권한 계산을 쓰는 MySQL 통합 테스트가 본다.
        fixture.cohorts.active = null

        managementCalls().forEach { (label, call) ->
            expect(authenticated(call(), ORGANIZER, MANAGER), 404, "COHORT-404-1", label)
            expect(authenticated(call(), ORGANIZER), 403, "GLOBAL-403-01", label)
        }
    }

    // ---------- OpenAPI ----------

    @Test
    fun `OpenAPI 스펙에 경로와 요청 응답 필드와 오류 응답이 그대로 드러난다`() {
        val document =
            mapper.readTree(
                mvc.perform(get("/v3/api-docs"))
                    .andExpect { assertThat(it.response.status).isEqualTo(200) }
                    .andReturn()
                    .response
                    .contentAsString,
            )
        val paths = document["paths"]
        val schemas = document["components"]["schemas"]

        assertThat(fields(paths)).containsExactlyInAnyOrder(BOARD, SELECTION, MANAGEMENT)
        assertThat(fields(paths[BOARD])).containsExactly("get")
        assertThat(fields(paths[SELECTION])).containsExactly("put")
        assertThat(fields(paths[MANAGEMENT])).containsExactlyInAnyOrder("get", "put")
        val board = paths[BOARD]["get"]
        val selection = paths[SELECTION]["put"]
        val managementGet = paths[MANAGEMENT]["get"]
        val managementPut = paths[MANAGEMENT]["put"]
        listOf(board, selection, managementGet, managementPut).forEach { operation ->
            assertThat(operation["operationId"].asText()).doesNotContainPattern("-[A-Za-z0-9_]+$")
            listOf("401", "403", "404").forEach { status ->
                assertThat(ref(operation, status)).describedAs(status).isEqualTo("#/components/schemas/CustomResponseVoid")
            }
        }

        // 로그인한 회원 ID 는 파라미터로 드러나지 않고 경로 변수만 있다.
        assertThat(board["parameters"].map { it["name"].asText() }).containsExactly("requestId")
        assertThat(selection["parameters"].map { it["name"].asText() }).containsExactly("requestId", "menuId")
        (board["parameters"] + selection["parameters"]).forEach { parameter ->
            assertThat(parameter["in"].asText()).isEqualTo("path")
            assertThat(parameter["required"].asBoolean()).isTrue()
            assertThat(parameter["schema"]["type"].asText()).isEqualTo("integer")
            assertThat(parameter["schema"]["format"].asText()).isEqualTo("int64")
        }
        assertThat(managementGet.path("parameters").isMissingNode).isTrue()
        assertThat(managementPut.path("parameters").isMissingNode).isTrue()

        // 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(responseCodes(board)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "500")
        assertThat(responseCodes(selection)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "500")
        // 400 은 같은 컨트롤러의 경로 변수 형식 오류 처리기에서 그 컨트롤러의 모든 경로에 붙는다.
        assertThat(responseCodes(managementGet)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500")
        assertThat(responseCodes(managementPut)).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500")
        listOf(board, selection).forEach { operation ->
            assertThat(ref(operation, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatTalkMenuBoardResponse")
            assertThat(ref(operation, "400")).isEqualTo("#/components/schemas/CustomResponseVoid")
            assertThat(ref(operation, "409")).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        listOf(managementGet, managementPut).forEach { operation ->
            assertThat(ref(operation, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatTalkMenuSetResponse")
        }
        assertThat(ref(managementPut, "400")).isEqualTo("#/components/schemas/CustomResponseVoid")

        // 요청 본문
        assertThat(board.path("requestBody").isMissingNode).isTrue()
        assertThat(managementGet.path("requestBody").isMissingNode).isTrue()
        mapOf(selection to "CoffeeChatTalkMenuSelectRequest", managementPut to "CoffeeChatTalkMenusReplaceRequest")
            .forEach { (operation, schema) ->
                val body = operation["requestBody"]
                assertThat(body["required"].asBoolean()).isTrue()
                assertThat(body["content"]["application/json"]["schema"]["\$ref"].asText())
                    .isEqualTo("#/components/schemas/$schema")
            }
        val selectRequest = schemas["CoffeeChatTalkMenuSelectRequest"]
        assertThat(fields(selectRequest["properties"])).containsExactly("selected")
        assertThat(selectRequest["required"].map { it.asText() }).containsExactly("selected")
        assertThat(selectRequest["properties"]["selected"]["type"].asText()).isEqualTo("boolean")
        val replaceRequest = schemas["CoffeeChatTalkMenusReplaceRequest"]
        assertThat(fields(replaceRequest["properties"])).containsExactly("menus")
        assertThat(replaceRequest["required"].map { it.asText() }).containsExactly("menus")
        assertThat(replaceRequest["properties"]["menus"]["type"].asText()).isEqualTo("array")
        assertThat(replaceRequest["properties"]["menus"]["items"]["\$ref"].asText())
            .endsWith("/CoffeeChatTalkMenuContentRequest")
        val contentRequest = schemas["CoffeeChatTalkMenuContentRequest"]
        assertThat(fields(contentRequest["properties"])).containsExactly("content")
        assertThat(contentRequest["required"].map { it.asText() }).containsExactly("content")
        assertThat(contentRequest["properties"]["content"]["type"].asText()).isEqualTo("string")

        // 응답 본문
        val boardResponse = schemas["CoffeeChatTalkMenuBoardResponse"]
        assertThat(fields(boardResponse["properties"])).containsExactlyInAnyOrder(*BOARD_FIELDS.toTypedArray())
        assertThat(boardResponse["required"].map { it.asText() }).containsExactlyInAnyOrder(*BOARD_FIELDS.toTypedArray())
        assertThat(boardResponse["properties"]["menus"]["items"]["\$ref"].asText())
            .endsWith("/CoffeeChatTalkMenuBoardItemResponse")
        assertThat(boardResponse["properties"]["completed"]["type"].asText()).isEqualTo("boolean")
        assertThat(boardResponse["properties"]["selectedCount"]["type"].asText()).isEqualTo("integer")
        assertThat(boardResponse["properties"]["totalCount"]["type"].asText()).isEqualTo("integer")
        val boardItem = schemas["CoffeeChatTalkMenuBoardItemResponse"]
        assertThat(fields(boardItem["properties"])).containsExactlyInAnyOrder(*BOARD_ITEM_FIELDS.toTypedArray())
        assertThat(boardItem["required"].map { it.asText() }).containsExactlyInAnyOrder(*BOARD_ITEM_FIELDS.toTypedArray())
        assertThat(boardItem["properties"]["selected"]["type"].asText()).isEqualTo("boolean")
        assertThat(boardItem["properties"]["menuId"]["format"].asText()).isEqualTo("int64")
        val setResponse = schemas["CoffeeChatTalkMenuSetResponse"]
        assertThat(fields(setResponse["properties"])).containsExactlyInAnyOrder(*SET_FIELDS.toTypedArray())
        assertThat(setResponse["properties"]["menus"]["items"]["\$ref"].asText()).endsWith("/CoffeeChatTalkMenuResponse")
        assertThat(fields(schemas["CoffeeChatTalkMenuResponse"]["properties"]))
            .containsExactlyInAnyOrder(*SET_ITEM_FIELDS.toTypedArray())
    }

    // ---------- 도우미 ----------

    private fun member(id: Long): MemberId = MemberId(id)

    private fun request(): CoffeeChatRequestId = CoffeeChatRequestId(requestId)

    private fun menu(index: Int): CoffeeChatTalkMenuId = CoffeeChatTalkMenuId(menuIds[index])

    private fun board(id: Long = requestId): String = "$REQUESTS/$id/talk-menus"

    private fun selection(
        menuId: Long,
        id: Long = requestId,
    ): String = "$REQUESTS/$id/talk-menus/$menuId"

    private fun select(
        menuId: Long,
        selected: Boolean,
        id: Long = requestId,
    ): MockHttpServletRequestBuilder = json(put(selection(menuId, id)), """{"selected":$selected}""")

    /** [contents] 는 JSON 문자열 안에 그대로 넣는다. 이스케이프가 필요한 글자는 호출하는 쪽이 이스케이프해 넘긴다. */
    private fun replace(contents: List<String>): MockHttpServletRequestBuilder = json(put(MANAGEMENT), """{"menus":[${contents.joinToString(",") { """{"content":"$it"}""" }}]}""")

    /** 참여자 API 두 개를 인증 정보 없이 만든다. 선택과 해제를 각각 넣는다. */
    private fun memberCalls(requestId: Long = this.requestId): List<Pair<String, () -> MockHttpServletRequestBuilder>> =
        listOf(
            "board" to { get(board(requestId)) },
            "select" to { select(menuIds[0], true, requestId) },
            "deselect" to { select(menuIds[0], false, requestId) },
        )

    private fun managementCalls(): List<Pair<String, () -> MockHttpServletRequestBuilder>> =
        listOf(
            "management get" to { get(MANAGEMENT) },
            "management put" to { replace(DESIGN_CONTENTS) },
        )

    private fun fields(node: JsonNode): List<String> = node.fieldNames().asSequence().toList()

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

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        actorMemberId: Long,
        authorities: Array<String> = MEMBER,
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
        CoffeeChatTalkMenuQueryController::class,
        CoffeeChatTalkMenuCommandController::class,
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

        // 운영과 같은 Spring Boot ObjectMapper 로 요청을 읽고 응답을 쓴다.
        override fun extendMessageConverters(converters: MutableList<HttpMessageConverter<*>>) {
            converters.filterIsInstance<MappingJackson2HttpMessageConverter>().forEach { it.objectMapper = objectMapper }
        }

        @Bean fun fixture(): CoffeeChatTalkMenuTestFixture = CoffeeChatTalkMenuTestFixture()

        @Bean
        fun coffeeChatTalkMenuQueryService(fixture: CoffeeChatTalkMenuTestFixture): CoffeeChatTalkMenuQueryService = fixture.queryService

        @Bean
        fun coffeeChatTalkMenuCommandService(fixture: CoffeeChatTalkMenuTestFixture): CoffeeChatTalkMenuCommandService = fixture.commandService

        @Bean
        fun coffeeChatTalkMenuSelectionService(fixture: CoffeeChatTalkMenuTestFixture): CoffeeChatTalkMenuSelectionService = fixture.selectionService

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
        const val BOARD = "/v1/coffee-chats/requests/{requestId}/talk-menus"
        const val SELECTION = "/v1/coffee-chats/requests/{requestId}/talk-menus/{menuId}"
        const val MANAGEMENT = "/v1/coffee-chats/talk-menus/management"

        val MEMBER = arrayOf("read:member")
        val MANAGER = arrayOf("read:member", "update:member")

        val BOARD_FIELDS = listOf("requestId", "menus", "selectedCount", "totalCount", "completed")
        val BOARD_ITEM_FIELDS = listOf("menuId", "displayOrder", "content", "selected")
        val SET_FIELDS = listOf("cohortId", "requiredCount", "menus")
        val SET_ITEM_FIELDS = listOf("menuId", "displayOrder", "content")
    }
}
