package core.application.coffeeChat.request.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 커피챗 신청 상세 조회와 열람 기록·수락·거절·철회 API 의 경로·권한·JSON 필드 이름·오류 코드·OpenAPI 스펙이
 * 의도와 다르게 바뀌는 것을 막는다. 컨트롤러와 서비스, 알림 기록은 실제 구현이고 저장소만 Fake 다.
 * 오픈채팅 링크와 거절 사유가 HTTP 응답 본문에 새지 않는지도 응답 원문으로 확인한다.
 */
@SpringJUnitConfig(CoffeeChatRequestResponseContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatRequestResponseContractControllerTest {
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
    fun `신청 상세와 응답 API 경로와 권한은 고정이다`() {
        assertThat(
            endpoints(
                CoffeeChatRequestQueryController::class.java,
                CoffeeChatRequestResponseCommandController::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "GET /v1/coffee-chats/requests/{requestId} hasAuthority('read:member')",
            "POST /v1/coffee-chats/requests/{requestId}/view hasAuthority('read:member')",
            "POST /v1/coffee-chats/requests/{requestId}/accept hasAuthority('read:member')",
            "POST /v1/coffee-chats/requests/{requestId}/reject hasAuthority('read:member')",
            "POST /v1/coffee-chats/requests/{requestId}/withdraw hasAuthority('read:member')",
        )
    }

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 아무것도 바뀌지 않는다`() {
        val id = pending()

        allCalls(id).forEach { (label, call) ->
            expect(call(), 401, "GLOBAL-401-01", label)
            // 현재 기수 역할이 없으면 read:member 가 없다.
            expect(authenticated(call(), RECEIVER, authorities = arrayOf("read:session")), 403, "GLOBAL-403-01", label)
            expect(authenticated(call(), REQUESTER, authorities = emptyArray()), 403, "GLOBAL-403-01", label)
        }

        assertUntouched(id)
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 모든 API 에서 같은 404 응답이다`() {
        val id = pending()

        allCalls(id).zip(allCalls(999)).forEach { (existing, missing) ->
            val asStranger = mvc.perform(authenticated(existing.second(), STRANGER)).andReturn().response
            val notExists = mvc.perform(authenticated(missing.second(), RECEIVER)).andReturn().response

            assertThat(asStranger.status).describedAs(existing.first).isEqualTo(404)
            assertThat(mapper.readTree(asStranger.contentAsByteArray)["code"].asText()).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
            // 신청이 있는지 드러나지 않게 응답 본문이 완전히 같다.
            assertThat(asStranger.contentAsString).describedAs(existing.first).isEqualTo(notExists.contentAsString)
            assertThat(asStranger.contentAsString).doesNotContain(STORY, "open.kakao", PLACE_NAME)
        }

        assertUntouched(id)
    }

    @Test
    fun `신청 ID 가 숫자가 아니면 400 이다`() {
        listOf(
            get("$REQUESTS/abc"),
            post("$REQUESTS/abc/view"),
            json(post("$REQUESTS/abc/accept"), acceptBody()),
            json(post("$REQUESTS/abc/reject"), rejectBody()),
            post("$REQUESTS/abc/withdraw"),
        ).forEach { call -> expect(authenticated(call, RECEIVER), 400, "GLOBAL-400-01") }
    }

    @Test
    fun `받은 회원의 상세 응답에는 약속된 필드만 있고 링크와 거절 사유는 없다`() {
        val id = pending()

        val detail = data(authenticated(get("$REQUESTS/$id"), RECEIVER), 200)

        assertThat(detail.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(*DETAIL_FIELDS.toTypedArray())
        assertThat(detail["requestId"].asLong()).isEqualTo(id)
        assertThat(detail["status"].asText()).isEqualTo("PENDING")
        assertThat(detail["direction"].asText()).isEqualTo("RECEIVED")
        assertThat(detail["currentResponder"].asBoolean()).isTrue()
        assertThat(detail["availableActions"].map { it.asText() }).containsExactly("ACCEPT", "REJECT")
        assertThat(detail["currentRound"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("roundNo", "firstProposedAt", "secondProposedAt", "responseDueAt")
        assertThat(detail["currentRound"]["roundNo"].asInt()).isEqualTo(1)
        // 시각은 UTC ISO-8601 문자열이다.
        assertThat(detail["currentRound"]["firstProposedAt"].asText()).isEqualTo("2027-01-04T10:00:00Z")
        assertThat(detail["currentRound"]["secondProposedAt"].asText()).isEqualTo("2027-01-04T11:00:00Z")
        assertThat(detail["currentRound"]["responseDueAt"].asText()).isEqualTo("2027-01-05T02:59:00Z")
        assertThat(detail["requestedAt"].asText()).isEqualTo("2026-12-29T02:59:00Z")
        assertThat(detail["counterpart"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("memberId", "name", "part", "businessCard")
        assertThat(detail["counterpart"]["memberId"].asLong()).isEqualTo(REQUESTER)
        assertThat(detail["counterpart"]["name"].asText()).isEqualTo("디퍼1")
        assertThat(detail["counterpart"]["part"].asText()).isEqualTo("SERVER")
        assertThat(detail["counterpart"]["businessCard"]["memberId"].asLong()).isEqualTo(REQUESTER)
        assertThat(detail["story"].asText()).isEqualTo(STORY)
        assertThat(detail["place"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(detail["confirmedStartAt"].isNull).isTrue()
        assertThat(detail["openChatUrl"].isNull).isTrue()
        assertThat(detail["reapplyAvailableAt"].isNull).isTrue()
        // 조회는 열람을 기록하지 않는다.
        assertUntouched(id)
    }

    @Test
    fun `신청한 회원의 상세는 보낸 방향이고 상대는 받은 회원이다`() {
        val id = pending()

        val detail = data(authenticated(get("$REQUESTS/$id"), REQUESTER), 200)

        assertThat(detail["direction"].asText()).isEqualTo("SENT")
        assertThat(detail["currentResponder"].asBoolean()).isFalse()
        assertThat(detail["availableActions"].map { it.asText() }).containsExactly("WITHDRAW")
        assertThat(detail["counterpart"]["memberId"].asLong()).isEqualTo(RECEIVER)
        assertThat(detail["counterpart"]["part"].asText()).isEqualTo("DESIGN")
    }

    @Test
    fun `열람 기록은 204 이고 받은 회원이 처음 불렀을 때만 알림이 생긴다`() {
        val id = pending()

        // 신청한 회원이 불러도 성공하지만 아무것도 기록하지 않는다.
        expect(authenticated(post("$REQUESTS/$id/view"), REQUESTER), 204, "GLOBAL-204-01")
        assertUntouched(id)

        repeat(2) { expect(authenticated(post("$REQUESTS/$id/view"), RECEIVER), 204, "GLOBAL-204-01") }

        assertThat(fixture.requests.all().single().firstViewedAt).isEqualTo(NOW)
        val notification = fixture.inbox.all().single()
        assertThat(notification.recipientId.value).isEqualTo(REQUESTER)
        assertThat(notification.type).isEqualTo("REQUEST_VIEWED")
        assertThat(fixture.notificationCalls).hasSize(1)
    }

    @Test
    fun `수락하면 200 과 확정 상태를 돌려주고 그 뒤 상세에서 두 당사자에게만 링크가 보인다`() {
        val id = pending()

        val response = mvc.perform(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody(MONDAY_20)), RECEIVER)).andReturn().response

        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        // 수락 응답 자체에는 링크·이야기·장소가 없다.
        assertThat(response.contentAsString).doesNotContain("open.kakao", "openChatUrl", STORY, PLACE_NAME)
        val state = mapper.readTree(response.contentAsByteArray)["data"]
        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["requestId"].asLong()).isEqualTo(id)
        assertThat(state["status"].asText()).isEqualTo("CONFIRMED")
        assertThat(state["statusChangedAt"].asText()).isEqualTo("2026-12-29T03:00:00Z")
        assertThat(state["confirmedStartAt"].asText()).isEqualTo("2027-01-04T11:00:00Z")
        assertThat(state["availableActions"]).isEmpty()

        listOf(REQUESTER, RECEIVER).forEach { viewer ->
            val detail = data(authenticated(get("$REQUESTS/$id"), viewer), 200)
            assertThat(detail["status"].asText()).isEqualTo("CONFIRMED")
            assertThat(detail["openChatUrl"].asText()).isEqualTo(OPEN_CHAT_URL)
            assertThat(detail["confirmedStartAt"].asText()).isEqualTo("2027-01-04T11:00:00Z")
            assertThat(detail["availableActions"]).isEmpty()
        }
        expect(authenticated(get("$REQUESTS/$id"), STRANGER), 404, "COFFEE_CHAT_REQUEST-404-02")
        assertThat(fixture.inbox.all().map { it.type }).containsExactly("REQUEST_CONFIRMED", "REQUEST_CONFIRMED")
    }

    @Test
    fun `같은 후보로 다시 수락하면 200 이고 다른 후보면 409 다`() {
        val id = pending()
        val first = data(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody(MONDAY_19)), RECEIVER), 200)

        // 같은 순간을 다른 오프셋으로 보내도 같은 후보다.
        val again = data(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody("2027-01-04T10:00:00Z")), RECEIVER), 200)
        assertThat(again).isEqualTo(first)
        expect(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody(MONDAY_20)), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-08")
        assertThat(fixture.notificationCalls).hasSize(2)
    }

    @Test
    fun `수락 요청의 입력과 상태 오류는 종류별 오류 코드로 응답한다`() {
        val id = pending()
        val accept = { body: String, actor: Long -> authenticated(json(post("$REQUESTS/$id/accept"), body), actor) }

        listOf("{}", """{"selectedProposedAt":null}""", """{"selectedProposedAt":["a"]}""", "").forEach { body ->
            expect(accept(body, RECEIVER), 400, "GLOBAL-400-01", body)
        }
        listOf("2027-01-04T19:00:00", "2027-01-04", "soon").forEach { text ->
            expect(accept(acceptBody(text), RECEIVER), 400, "COFFEE_CHAT_REQUEST-400-02", text)
        }
        expect(accept(acceptBody("2027-01-04T19:30:00+09:00"), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-09")
        expect(accept(acceptBody(), REQUESTER), 403, "COFFEE_CHAT_REQUEST-403-01")
        assertUntouched(id)

        // 활성 기수가 없으면 COHORT-404-1.
        fixture.deepers.deactivateAllCohorts()
        expect(accept(acceptBody(), RECEIVER), 404, "COHORT-404-1")
        fixture.deepers.cohorts.activeCohortId = CoffeeChatRequestTestFixture.COHORT

        // 상대가 현재 기수 활동 회원이 아니면 409-11, 응답하는 본인이 아니면 MEMBER-404-04.
        fixture.deepers.loseEligibility(fixture.requests.all().single().requesterId)
        expect(accept(acceptBody(), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-11")
        fixture.deepers.loseEligibility(fixture.requests.all().single().receiverId)
        expect(accept(acceptBody(), RECEIVER), 404, "MEMBER-404-04")
        assertUntouched(id)
    }

    @Test
    fun `같은 시작 시각의 확정 약속이 있으면 409-12 이고 지난 후보는 409-10 이다`() {
        fixture.existingRequest(STRANGER, RECEIVER, status = CoffeeChatRequestStatus.CONFIRMED)
        val id = pending()

        expect(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody(MONDAY_19)), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-12")

        fixture.clock.now = NOW.plusSeconds(6 * 24 * 3600L + 7 * 3600L)
        expect(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody(MONDAY_19)), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-10")
    }

    @Test
    fun `거절하면 200 이고 사유는 어떤 응답에도 나오지 않는다`() {
        val id = pending()
        val secret = "개인 사정으로 어렵습니다"

        val response =
            mvc.perform(authenticated(json(post("$REQUESTS/$id/reject"), rejectBody("CUSTOM", secret)), RECEIVER)).andReturn().response

        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        val state = mapper.readTree(response.contentAsByteArray)["data"]
        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["status"].asText()).isEqualTo("REJECTED")
        assertThat(state["confirmedStartAt"].isNull).isTrue()
        assertThat(state["availableActions"]).isEmpty()
        // 사유는 저장됐지만 거절 응답과 두 당사자의 상세 어디에도 없다.
        assertThat(fixture.requests.rejections.getValue(id).detail).isEqualTo(secret)
        val bodies =
            listOf(response.contentAsString) +
                listOf(REQUESTER, RECEIVER).map {
                    mvc.perform(authenticated(get("$REQUESTS/$id"), it)).andReturn().response.contentAsString
                }
        bodies.forEach { body ->
            assertThat(body).doesNotContain(secret, "CUSTOM", "rejectReason", "reason", "detail", "open.kakao")
        }
        // 신청한 회원에게는 재신청 가능 시각이 내려간다(거절 시각 + 7일). 받은 회원에게는 없다.
        assertThat(data(authenticated(get("$REQUESTS/$id"), REQUESTER), 200)["reapplyAvailableAt"].asText())
            .isEqualTo("2027-01-05T03:00:00Z")
        assertThat(data(authenticated(get("$REQUESTS/$id"), RECEIVER), 200)["reapplyAvailableAt"].isNull).isTrue()
        val notification = fixture.inbox.all().single()
        assertThat(notification.type).isEqualTo("REQUEST_REJECTED")
        assertThat(notification.title + notification.body + notification.payload).doesNotContain(secret)
    }

    @Test
    fun `거절 요청의 입력과 상태 오류는 종류별 오류 코드로 응답한다`() {
        val id = pending()
        val reject = { body: String, actor: Long -> authenticated(json(post("$REQUESTS/$id/reject"), body), actor) }

        listOf("{}", """{"reason":null}""", """{"reason":"UNKNOWN"}""", """{"reason":"CUSTOM","detail":["a"]}""", "").forEach { body ->
            expect(reject(body, RECEIVER), 400, "GLOBAL-400-01", body)
        }
        listOf(
            rejectBody("CUSTOM"),
            rejectBody("CUSTOM", "   "),
            rejectBody("CUSTOM", "가".repeat(301)),
            rejectBody("NO_CAPACITY", "바빠요"),
            rejectBody("SCHEDULE_MISMATCH", ""),
        ).forEach { body -> expect(reject(body, RECEIVER), 400, "COFFEE_CHAT_REQUEST-400-11", body) }
        expect(reject(rejectBody(), REQUESTER), 403, "COFFEE_CHAT_REQUEST-403-01")
        assertUntouched(id)

        listOf("SCHEDULE_MISMATCH", "NO_CAPACITY", "DIFFERENT_INTEREST").forEach { reason ->
            val next = pending()
            assertThat(data(authenticated(json(post("$REQUESTS/$next/reject"), rejectBody(reason)), RECEIVER), 200)["status"].asText())
                .isEqualTo("REJECTED")
        }
    }

    @Test
    fun `철회하면 200 과 철회 상태를 돌려주고 받은 회원은 철회할 수 없다`() {
        val id = pending()

        expect(authenticated(post("$REQUESTS/$id/withdraw"), RECEIVER), 403, "COFFEE_CHAT_REQUEST-403-02")
        assertUntouched(id)

        val state = data(authenticated(post("$REQUESTS/$id/withdraw"), REQUESTER), 200)
        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["status"].asText()).isEqualTo("WITHDRAWN")
        assertThat(state["availableActions"]).isEmpty()
        expect(authenticated(post("$REQUESTS/$id/withdraw"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-08")
        listOf(REQUESTER, RECEIVER).forEach { viewer ->
            val detail = data(authenticated(get("$REQUESTS/$id"), viewer), 200)
            assertThat(detail["status"].asText()).isEqualTo("WITHDRAWN")
            assertThat(detail["openChatUrl"].isNull).isTrue()
            assertThat(detail["reapplyAvailableAt"].isNull).isTrue()
        }
        assertThat(fixture.inbox.all().single().type).isEqualTo("REQUEST_WITHDRAWN")
    }

    @Test
    fun `응답 기한이 지나면 상세는 만료로 보이고 열람 수락 거절 철회는 409-07 이다`() {
        val id = pending()
        fixture.clock.now = fixture.requests.all().single().responseDueAt

        listOf(REQUESTER, RECEIVER).forEach { viewer ->
            val raw = mvc.perform(authenticated(get("$REQUESTS/$id"), viewer)).andReturn().response.contentAsString
            val detail = mapper.readTree(raw)["data"]
            assertThat(detail["status"].asText()).isEqualTo("EXPIRED")
            assertThat(detail["availableActions"]).isEmpty()
            assertThat(raw).doesNotContain("open.kakao")
        }
        assertThat(data(authenticated(get("$REQUESTS/$id"), REQUESTER), 200)["reapplyAvailableAt"].asText())
            .isEqualTo("2027-01-12T02:59:00Z")
        expect(authenticated(post("$REQUESTS/$id/view"), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-07")
        expect(authenticated(json(post("$REQUESTS/$id/accept"), acceptBody()), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-07")
        expect(authenticated(json(post("$REQUESTS/$id/reject"), rejectBody()), RECEIVER), 409, "COFFEE_CHAT_REQUEST-409-07")
        expect(authenticated(post("$REQUESTS/$id/withdraw"), REQUESTER), 409, "COFFEE_CHAT_REQUEST-409-07")
        assertUntouched(id)
    }

    @Test
    fun `확정 전과 거절 철회 만료 상태의 상세에는 링크 문자열이 전혀 없다`() {
        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.WITHDRAWN,
            CoffeeChatRequestStatus.EXPIRED,
        ).forEach { status ->
            val id = fixture.existingRequest(REQUESTER, RECEIVER, status = status).requireId().value
            listOf(REQUESTER, RECEIVER).forEach { viewer ->
                val raw = mvc.perform(authenticated(get("$REQUESTS/$id"), viewer)).andReturn().response.contentAsString
                assertThat(mapper.readTree(raw)["data"]["status"].asText()).isEqualTo(status.name)
                assertThat(raw).describedAs("$status $viewer").doesNotContain("open.kakao")
            }
        }
    }

    @Test
    fun `OpenAPI 스펙에 경로와 요청 응답 필드와 오류 응답이 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect { assertThat(it.response.status).isEqualTo(200) }.andReturn().response.contentAsString)
        val paths = document["paths"]
        val schemas = document["components"]["schemas"]

        assertThat(paths.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(DETAIL, "$DETAIL/view", "$DETAIL/accept", "$DETAIL/reject", "$DETAIL/withdraw")
        assertThat(paths[DETAIL].fieldNames().asSequence().toList()).containsExactly("get")
        listOf("view", "accept", "reject", "withdraw").forEach { action ->
            assertThat(paths["$DETAIL/$action"].fieldNames().asSequence().toList()).containsExactly("post")
        }
        val operations =
            mapOf(
                "detail" to paths[DETAIL]["get"],
                "view" to paths["$DETAIL/view"]["post"],
                "accept" to paths["$DETAIL/accept"]["post"],
                "reject" to paths["$DETAIL/reject"]["post"],
                "withdraw" to paths["$DETAIL/withdraw"]["post"],
            )
        operations.forEach { (name, operation) ->
            assertThat(operation["operationId"].asText()).describedAs(name).doesNotContainPattern("-[A-Za-z0-9_]+$")
            // 로그인한 회원 ID 는 파라미터로 드러나지 않고 경로의 신청 ID 만 있다.
            assertThat(operation["parameters"].map { it["name"].asText() }).describedAs(name).containsExactly("requestId")
            val requestId = operation["parameters"].single()
            assertThat(requestId["in"].asText()).isEqualTo("path")
            assertThat(requestId["required"].asBoolean()).isTrue()
            assertThat(requestId["schema"]["type"].asText()).isEqualTo("integer")
            assertThat(requestId["schema"]["format"].asText()).isEqualTo("int64")
            listOf("400", "401", "403", "404").forEach { status ->
                assertThat(ref(operation, status)).describedAs("$name $status").isEqualTo("#/components/schemas/CustomResponseVoid")
            }
        }
        // 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(responseCodes(operations.getValue("detail"))).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500")
        assertThat(responseCodes(operations.getValue("view"))).containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "500")
        listOf("accept", "reject", "withdraw").forEach { name ->
            val operation = operations.getValue(name)
            assertThat(responseCodes(operation)).describedAs(name).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "500")
            assertThat(ref(operation, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatRequestStateResponse")
            assertThat(ref(operation, "409")).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        // 활성 기수를 보는 것은 수락뿐이다.
        val readsCohort = operations.filterValues { it["responses"]["404"]["description"].asText().contains("COHORT-404-1") }.keys
        assertThat(readsCohort).containsExactly("accept")
        assertThat(ref(operations.getValue("detail"), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatRequestDetailResponse")
        assertThat(operations.getValue("view")["responses"]["204"].path("content").isMissingNode)
            .`as`("204 응답에는 본문 스키마가 없다")
            .isTrue()
        assertThat(ref(operations.getValue("view"), "409")).isEqualTo("#/components/schemas/CustomResponseVoid")

        // 요청 본문
        assertThat(operations.getValue("detail").path("requestBody").isMissingNode).isTrue()
        assertThat(operations.getValue("view").path("requestBody").isMissingNode).isTrue()
        assertThat(operations.getValue("withdraw").path("requestBody").isMissingNode).isTrue()
        mapOf("accept" to "CoffeeChatRequestAcceptRequest", "reject" to "CoffeeChatRequestRejectRequest").forEach { (name, schema) ->
            val body = operations.getValue(name)["requestBody"]
            assertThat(body["required"].asBoolean()).isTrue()
            assertThat(body["content"]["application/json"]["schema"]["\$ref"].asText()).isEqualTo("#/components/schemas/$schema")
        }
        val acceptRequest = schemas["CoffeeChatRequestAcceptRequest"]
        assertThat(acceptRequest["properties"].fieldNames().asSequence().toList()).containsExactly("selectedProposedAt")
        assertThat(acceptRequest["required"].map { it.asText() }).containsExactly("selectedProposedAt")
        assertThat(acceptRequest["properties"]["selectedProposedAt"]["type"].asText()).isEqualTo("string")
        val rejectRequest = schemas["CoffeeChatRequestRejectRequest"]
        assertThat(rejectRequest["properties"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("reason", "detail")
        assertThat(rejectRequest["required"].map { it.asText() }).containsExactly("reason")
        assertThat(rejectRequest["properties"]["reason"]["enum"].map { it.asText() })
            .containsExactly("SCHEDULE_MISMATCH", "NO_CAPACITY", "DIFFERENT_INTEREST", "CUSTOM")

        // 응답 본문
        val detail = schemas["CoffeeChatRequestDetailResponse"]["properties"]
        assertThat(detail.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*DETAIL_FIELDS.toTypedArray())
        assertThat(detail["status"]["enum"].map { it.asText() })
            .containsExactly("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        assertThat(detail["direction"]["enum"].map { it.asText() }).containsExactly("SENT", "RECEIVED")
        assertThat(detail["currentResponder"]["type"].asText()).isEqualTo("boolean")
        assertThat(detail["availableActions"]["type"].asText()).isEqualTo("array")
        assertThat(detail["availableActions"]["items"]["enum"].map { it.asText() }).containsExactly("ACCEPT", "REJECT", "WITHDRAW", "NUDGE")
        assertThat(detail["currentRound"]["\$ref"].asText()).endsWith("/CoffeeChatRequestRoundResponse")
        assertThat(detail["counterpart"]["\$ref"].asText()).endsWith("/CoffeeChatRequestCounterpartResponse")
        assertThat(detail["place"]["\$ref"].asText()).endsWith("/CoffeeChatRequestPlaceResponse")
        listOf("requestedAt", "confirmedStartAt", "reapplyAvailableAt").forEach {
            assertThat(detail[it]["format"].asText()).describedAs(it).isEqualTo("date-time")
        }
        listOf("confirmedStartAt", "openChatUrl", "reapplyAvailableAt").forEach {
            assertThat(detail[it]["nullable"].asBoolean()).describedAs(it).isTrue()
        }
        assertThat(schemas["CoffeeChatRequestRoundResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("roundNo", "firstProposedAt", "secondProposedAt", "responseDueAt")
        val counterpart = schemas["CoffeeChatRequestCounterpartResponse"]["properties"]
        assertThat(counterpart.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("memberId", "name", "part", "businessCard")
        assertThat(counterpart["businessCard"].toString()).contains("BusinessCardResponse")
        val state = schemas["CoffeeChatRequestStateResponse"]["properties"]
        assertThat(state.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATE_FIELDS.toTypedArray())
        assertThat(state["status"]["enum"].map { it.asText() })
            .containsExactly("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        // 거절 사유는 어떤 응답 스키마에도 없고, 오픈채팅 링크는 상세 응답에만 있다.
        listOf("CoffeeChatRequestDetailResponse", "CoffeeChatRequestStateResponse").forEach {
            assertThat(schemas[it]["properties"].fieldNames().asSequence().toList()).doesNotContain("rejectReason", "reason", "detail")
        }
        assertThat(schemas["CoffeeChatRequestStateResponse"].toString()).doesNotContain("openChatUrl")
    }

    private fun pending(): Long = fixture.existingRequest(REQUESTER, RECEIVER).requireId().value

    /** 다섯 API 를 인증 정보 없이 만든다. */
    private fun allCalls(id: Long): List<Pair<String, () -> MockHttpServletRequestBuilder>> =
        listOf(
            "detail" to { get("$REQUESTS/$id") },
            "view" to { post("$REQUESTS/$id/view") },
            "accept" to { json(post("$REQUESTS/$id/accept"), acceptBody()) },
            "reject" to { json(post("$REQUESTS/$id/reject"), rejectBody()) },
            "withdraw" to { post("$REQUESTS/$id/withdraw") },
        )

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

    /** 신청이 처음 그대로이고 알림이 하나도 기록되지 않았다. */
    private fun assertUntouched(id: Long) {
        val stored = fixture.requests.all().single { it.requireId().value == id }
        assertThat(stored.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(stored.firstViewedAt).isNull()
        assertThat(stored.confirmedStartAt).isNull()
        assertThat(fixture.requests.rejections).doesNotContainKey(id)
        assertThat(fixture.notificationCalls).isEmpty()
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
        CoffeeChatRequestResponseCommandController::class,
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
        fun coffeeChatRequestResponseService(fixture: CoffeeChatRequestTestFixture): CoffeeChatRequestResponseService = fixture.responseService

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

        val DETAIL_FIELDS =
            listOf(
                "requestId",
                "status",
                "direction",
                "currentRound",
                "currentResponder",
                "availableActions",
                "counterpart",
                "story",
                "place",
                "requestedAt",
                "confirmedStartAt",
                "openChatUrl",
                "reapplyAvailableAt",
            )
        val STATE_FIELDS = listOf("requestId", "status", "statusChangedAt", "confirmedStartAt", "availableActions")

        fun acceptBody(selectedProposedAt: String = MONDAY_19): String = """{"selectedProposedAt":"$selectedProposedAt"}"""

        fun rejectBody(
            reason: String = "SCHEDULE_MISMATCH",
            detail: String? = null,
        ): String = """{"reason":"$reason"""" + (detail?.let { ""","detail":"$it"""" } ?: "") + "}"
    }
}
