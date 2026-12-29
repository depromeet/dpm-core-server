package core.application.coffeeChat.review.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewQueryService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatReviewTestFixture
import core.application.support.CoffeeChatReviewTestFixture.Companion.CLOSES_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.MEETING_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.OPENS_AT
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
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
 * 커피챗 후기 작성·노쇼 접수와 작성 상태 조회 API 의 경로·권한·JSON 필드 이름·오류 코드·OpenAPI 스펙이
 * 의도와 다르게 바뀌는 것을 막는다. 컨트롤러와 서비스는 실제 구현이고 저장소만 Fake 다.
 * 상대가 쓴 후기의 내용(만남 여부·키워드·한 줄 후기)이 HTTP 응답 본문에 새지 않는지도 응답 원문으로 확인한다.
 */
@SpringJUnitConfig(CoffeeChatReviewContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
        // 운영과 같이 enum 자리에 순서 숫자를 받지 않는다.
        "spring.jackson.deserialization.fail-on-numbers-for-enums=true",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatReviewContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatReviewTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.member(REQUESTER)
        fixture.member(RECEIVER)
        fixture.member(STRANGER)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `후기 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatReviewQueryController::class.java, CoffeeChatReviewCommandController::class.java))
            .containsExactlyInAnyOrder(
                "GET /v1/coffee-chats/requests/{requestId}/reviews hasAuthority('read:member')",
                "POST /v1/coffee-chats/requests/{requestId}/reviews hasAuthority('read:member')",
            )
    }

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 아무것도 저장되지 않는다`() {
        val id = appointment()

        allCalls(id).forEach { (label, call) ->
            expect(call(), 401, "GLOBAL-401-01", label)
            // 현재 기수 역할이 없으면 read:member 가 없다.
            expect(authenticated(call(), RECEIVER, authorities = arrayOf("read:session")), 403, "GLOBAL-403-01", label)
            expect(authenticated(call(), REQUESTER, authorities = emptyArray()), 403, "GLOBAL-403-01", label)
        }

        assertThat(fixture.reviews.all()).isEmpty()
        assertThat(fixture.events).isEmpty()
    }

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 두 API 에서 같은 404 응답이다`() {
        val id = appointment()
        write(id, REQUESTER, metBody(comment = SECRET))

        listOf<(Long) -> MockHttpServletRequestBuilder>(
            { get(reviews(it)) },
            { json(post(reviews(it)), metBody()) },
            { json(post(reviews(it)), NO_SHOW_BODY) },
        ).forEach { call ->
            val stranger = mvc.perform(authenticated(call(id), STRANGER)).andReturn().response
            val missing = mvc.perform(authenticated(call(999), STRANGER)).andReturn().response

            assertThat(stranger.status).isEqualTo(404)
            assertThat(mapper.readTree(stranger.contentAsByteArray)["code"].asText()).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
            // 후기가 있는 약속인지, 약속이 있는지조차 구별할 수 없다.
            assertThat(stranger.contentAsString).isEqualTo(missing.contentAsString)
            assertThat(stranger.contentAsString).doesNotContain(SECRET, "COMFORTABLE", "WRITTEN")
        }
        assertThat(fixture.reviews.all()).hasSize(1)
    }

    @Test
    fun `신청 ID 가 숫자가 아니면 400 이다`() {
        listOf(get(reviews("abc")), json(post(reviews("abc")), metBody()), get(reviews("1.5"))).forEach { call ->
            expect(authenticated(call, REQUESTER), 400, "GLOBAL-400-01")
        }
    }

    @Test
    fun `만난 후기를 쓰면 201 이고 작성 뒤의 상태가 내려간다`() {
        val id = appointment()

        val data = data(authenticated(json(post(reviews(id)), metBody(listOf("INDUSTRY_INSIGHT", "NEW_PERSPECTIVE"), "유익했어요")), REQUESTER), 201)

        assertShape(data)
        assertThat(data["requestId"].asLong()).isEqualTo(id)
        assertThat(data["writableFrom"].asText()).isEqualTo("2027-01-04T15:00:00Z")
        assertThat(data["writableUntil"].asText()).isEqualTo("2027-01-06T15:00:00Z")
        assertThat(data["writable"].asBoolean()).isFalse()
        val mine = data["myReview"]
        assertThat(mine["status"].asText()).isEqualTo("WRITTEN")
        assertThat(mine["type"].asText()).isEqualTo("MET")
        // 보낸 순서가 아니라 정해진 키워드 순서로 내려간다.
        assertThat(mine["keywords"].map { it.asText() }).containsExactly("NEW_PERSPECTIVE", "INDUSTRY_INSIGHT")
        assertThat(mine["comment"].asText()).isEqualTo("유익했어요")
        assertThat(mine["writtenAt"].asText()).isEqualTo("2027-01-05T03:00:00Z")
        assertThat(data["counterpartReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
        assertThat(data["counterpartReview"]["writtenAt"].isNull).isTrue()
    }

    @Test
    fun `한 줄 후기 없이 쓰면 comment 는 null 이다`() {
        val id = appointment()

        listOf(REQUESTER to """{"type":"MET","keywords":["COMFORTABLE"]}""", RECEIVER to """{"type":"MET","keywords":["COMFORTABLE"],"comment":null}""")
            .forEach { (writer, body) ->
                val mine = data(authenticated(json(post(reviews(id)), body), writer), 201)["myReview"]

                assertThat(mine["comment"].isNull).isTrue()
                assertThat(mine["keywords"].map { it.asText() }).containsExactly("COMFORTABLE")
            }
    }

    @Test
    fun `노쇼를 접수하면 201 이고 키워드와 한 줄 후기는 비어 있다`() {
        val first = appointment()
        val second = appointment()
        val third = appointment()

        // 키워드를 빼도, null 이나 빈 배열로 보내도 접수된다.
        listOf(first to NO_SHOW_BODY, second to """{"type":"NO_SHOW","keywords":[]}""", third to """{"type":"NO_SHOW","keywords":null,"comment":null}""")
            .forEach { (id, body) ->
                val data = data(authenticated(json(post(reviews(id)), body), RECEIVER), 201)

                assertShape(data)
                assertThat(data["myReview"]["status"].asText()).isEqualTo("WRITTEN")
                assertThat(data["myReview"]["type"].asText()).isEqualTo("NO_SHOW")
                assertThat(data["myReview"]["keywords"]).isEmpty()
                assertThat(data["myReview"]["comment"].isNull).isTrue()
                assertThat(data["myReview"]["writtenAt"].asText()).isEqualTo("2027-01-05T03:00:00Z")
            }
        // 접수만 한다. 신청은 확정 그대로다.
        assertThat(fixture.requests.all().map { it.status }).containsOnly(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `본문이 틀리면 400 이고 아무것도 저장되지 않는다`() {
        val id = appointment()
        val tooLong = "가".repeat(301)

        listOf(
            // 형식 오류
            "" to "GLOBAL-400-01",
            "{" to "GLOBAL-400-01",
            "{}" to "GLOBAL-400-01",
            """{"type":null,"keywords":["COMFORTABLE"]}""" to "GLOBAL-400-01",
            """{"keywords":["COMFORTABLE"]}""" to "GLOBAL-400-01",
            // 알 수 없는 종류와 키워드
            """{"type":"LATE","keywords":["COMFORTABLE"]}""" to "GLOBAL-400-01",
            """{"type":"met","keywords":["COMFORTABLE"]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":["WANT_TO_MEET_AGAIN"]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":["COMFORTABLE","UNKNOWN"]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":["comfortable"]}""" to "GLOBAL-400-01",
            // enum 자리의 순서 숫자
            """{"type":0,"keywords":["COMFORTABLE"]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":[2]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":["2"]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":[null]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":["COMFORTABLE",null]}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":"COMFORTABLE"}""" to "GLOBAL-400-01",
            """{"type":"MET","keywords":{"COMFORTABLE":true}}""" to "GLOBAL-400-01",
            // 키워드 없음과 중복
            """{"type":"MET"}""" to "COFFEE_CHAT_REVIEW-400-01",
            """{"type":"MET","keywords":null}""" to "COFFEE_CHAT_REVIEW-400-01",
            """{"type":"MET","keywords":[]}""" to "COFFEE_CHAT_REVIEW-400-01",
            """{"type":"MET","keywords":[],"comment":"좋았어요"}""" to "COFFEE_CHAT_REVIEW-400-01",
            """{"type":"MET","keywords":["COMFORTABLE","COMFORTABLE"]}""" to "COFFEE_CHAT_REVIEW-400-01",
            """{"type":"MET","keywords":["COMFORTABLE","WELL_PREPARED","COMFORTABLE"]}""" to "COFFEE_CHAT_REVIEW-400-01",
            // 한 줄 후기
            metBody(comment = tooLong) to "COFFEE_CHAT_REVIEW-400-02",
            metBody(comment = "") to "COFFEE_CHAT_REVIEW-400-02",
            metBody(comment = "   ") to "COFFEE_CHAT_REVIEW-400-02",
            // 노쇼에 키워드나 한 줄 후기
            """{"type":"NO_SHOW","keywords":["COMFORTABLE"]}""" to "COFFEE_CHAT_REVIEW-400-03",
            """{"type":"NO_SHOW","comment":"오지 않았어요"}""" to "COFFEE_CHAT_REVIEW-400-03",
            """{"type":"NO_SHOW","comment":""}""" to "COFFEE_CHAT_REVIEW-400-03",
            """{"type":"NO_SHOW","keywords":["COMFORTABLE"],"comment":"오지 않았어요"}""" to "COFFEE_CHAT_REVIEW-400-03",
        ).forEach { (body, code) ->
            val response = mvc.perform(authenticated(json(post(reviews(id)), body), REQUESTER)).andReturn().response

            assertThat(response.status).describedAs("$body ${response.contentAsString}").isEqualTo(400)
            assertThat(mapper.readTree(response.contentAsByteArray)["code"].asText()).describedAs(body).isEqualTo(code)
            // 오류 응답에 보낸 한 줄 후기가 되돌아가지 않는다.
            assertThat(response.contentAsString).doesNotContain(tooLong, "오지 않았어요", "좋았어요")
        }

        assertThat(fixture.reviews.all()).isEmpty()
    }

    @Test
    fun `한 줄 후기는 300자까지 받는다`() {
        val id = appointment()
        val max = "가".repeat(300)

        val data = data(authenticated(json(post(reviews(id)), metBody(comment = max)), REQUESTER), 201)

        assertThat(data["myReview"]["comment"].asText()).isEqualTo(max)
    }

    @Test
    fun `이미 쓴 약속에 다시 보내면 409-04 이고 처음 쓴 내용이 남는다`() {
        val id = appointment()
        write(id, REQUESTER, metBody(comment = "처음 쓴 글"))

        listOf(metBody(comment = "처음 쓴 글"), metBody(listOf("WELL_PREPARED"), "고친 글"), NO_SHOW_BODY).forEach { body ->
            expect(authenticated(json(post(reviews(id)), body), REQUESTER), 409, "COFFEE_CHAT_REVIEW-409-04", body)
        }

        val mine = data(authenticated(get(reviews(id)), REQUESTER), 200)["myReview"]
        assertThat(mine["comment"].asText()).isEqualTo("처음 쓴 글")
        assertThat(mine["keywords"].map { it.asText() }).containsExactly("COMFORTABLE")
        assertThat(fixture.reviews.all()).hasSize(1)
    }

    @Test
    fun `작성 기간 전은 409-02 이고 기한이 지나면 409-03 이다`() {
        val id = appointment()

        fixture.clock.now = OPENS_AT.minusNanos(1_000)
        expect(authenticated(json(post(reviews(id)), metBody()), REQUESTER), 409, "COFFEE_CHAT_REVIEW-409-02")
        expect(authenticated(json(post(reviews(id)), NO_SHOW_BODY), RECEIVER), 409, "COFFEE_CHAT_REVIEW-409-02")
        fixture.clock.now = CLOSES_AT
        expect(authenticated(json(post(reviews(id)), metBody()), REQUESTER), 409, "COFFEE_CHAT_REVIEW-409-03")
        expect(authenticated(json(post(reviews(id)), NO_SHOW_BODY), RECEIVER), 409, "COFFEE_CHAT_REVIEW-409-03")

        assertThat(fixture.reviews.all()).isEmpty()
    }

    @Test
    fun `확정되지 않은 신청은 두 API 모두 409-01 이다`() {
        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val id = fixture.appointment(REQUESTER, RECEIVER, status = status).requireId().value

            allCalls(id).forEach { (label, call) ->
                expect(authenticated(call(), REQUESTER), 409, "COFFEE_CHAT_REVIEW-409-01", "$status $label")
                expect(authenticated(call(), RECEIVER), 409, "COFFEE_CHAT_REVIEW-409-01", "$status $label")
            }
        }
        assertThat(fixture.reviews.all()).isEmpty()
    }

    @Test
    fun `작성 상태 조회는 작성 전 작성 완료 기한 지남을 나와 상대에 대해 따로 준다`() {
        val id = appointment()

        // 작성 기간 전
        fixture.clock.now = MEETING_AT
        val before = data(authenticated(get(reviews(id)), REQUESTER), 200)
        assertShape(before)
        assertThat(before["requestId"].asLong()).isEqualTo(id)
        assertThat(before["writableFrom"].asText()).isEqualTo("2027-01-04T15:00:00Z")
        assertThat(before["writableUntil"].asText()).isEqualTo("2027-01-06T15:00:00Z")
        assertThat(before["writable"].asBoolean()).isFalse()
        assertThat(before["myReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
        assertThat(before["myReview"]["type"].isNull).isTrue()
        assertThat(before["myReview"]["keywords"].isArray).isTrue()
        assertThat(before["myReview"]["keywords"]).isEmpty()
        assertThat(before["myReview"]["comment"].isNull).isTrue()
        assertThat(before["myReview"]["writtenAt"].isNull).isTrue()
        assertThat(before["counterpartReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
        assertThat(before["counterpartReview"]["writtenAt"].isNull).isTrue()

        // 작성 기간 안: 신청한 회원만 쓴다.
        fixture.clock.now = OPENS_AT
        assertThat(data(authenticated(get(reviews(id)), REQUESTER), 200)["writable"].asBoolean()).isTrue()
        write(id, REQUESTER, metBody())
        val asRequester = data(authenticated(get(reviews(id)), REQUESTER), 200)
        val asReceiver = data(authenticated(get(reviews(id)), RECEIVER), 200)
        assertThat(asRequester["writable"].asBoolean()).isFalse()
        assertThat(asRequester["myReview"]["status"].asText()).isEqualTo("WRITTEN")
        assertThat(asRequester["myReview"]["writtenAt"].asText()).isEqualTo("2027-01-04T15:00:00Z")
        assertThat(asRequester["counterpartReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
        assertThat(asReceiver["writable"].asBoolean()).isTrue()
        assertThat(asReceiver["myReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
        assertThat(asReceiver["counterpartReview"]["status"].asText()).isEqualTo("WRITTEN")
        assertThat(asReceiver["counterpartReview"]["writtenAt"].asText()).isEqualTo("2027-01-04T15:00:00Z")

        // 기한이 지남: 쓰지 않은 쪽만 기한 지남이다.
        fixture.clock.now = CLOSES_AT
        val expiredForReceiver = data(authenticated(get(reviews(id)), RECEIVER), 200)
        assertShape(expiredForReceiver)
        assertThat(expiredForReceiver["writable"].asBoolean()).isFalse()
        assertThat(expiredForReceiver["myReview"]["status"].asText()).isEqualTo("EXPIRED")
        assertThat(expiredForReceiver["counterpartReview"]["status"].asText()).isEqualTo("WRITTEN")
        val expiredForRequester = data(authenticated(get(reviews(id)), REQUESTER), 200)
        assertThat(expiredForRequester["myReview"]["status"].asText()).isEqualTo("WRITTEN")
        assertThat(expiredForRequester["counterpartReview"]["status"].asText()).isEqualTo("EXPIRED")
    }

    @Test
    fun `상대가 쓴 후기의 내용은 어떤 응답에도 없다`() {
        val met = appointment()
        val noShow = appointment()
        write(met, REQUESTER, metBody(listOf("CLEAR_EXPLANATION", "INDUSTRY_INSIGHT"), SECRET))
        write(noShow, REQUESTER, NO_SHOW_BODY)

        // 받은 회원이 아직 쓰지 않았을 때: 응답 원문에 상대의 종류·키워드·한 줄 후기가 전혀 없다.
        listOf(met, noShow).forEach { id ->
            val response = mvc.perform(authenticated(get(reviews(id)), RECEIVER)).andReturn().response
            assertThat(response.status).isEqualTo(200)
            val data = mapper.readTree(response.contentAsByteArray)["data"]

            assertShape(data)
            assertThat(data["counterpartReview"]["status"].asText()).isEqualTo("WRITTEN")
            assertThat(data["counterpartReview"]["writtenAt"].asText()).isEqualTo("2027-01-05T03:00:00Z")
            assertThat(data["myReview"]["status"].asText()).isEqualTo("NOT_WRITTEN")
            assertThat(data["myReview"]["type"].isNull).isTrue()
            assertThat(data["myReview"]["keywords"]).isEmpty()
            assertThat(data["myReview"]["comment"].isNull).isTrue()
            assertThat(response.contentAsString).doesNotContain(SECRET, "CLEAR_EXPLANATION", "INDUSTRY_INSIGHT", "\"MET\"", "NO_SHOW")
        }

        // 받은 회원이 쓴 뒤에도(작성 응답과 그 뒤의 조회, 기한이 지난 뒤의 조회) 자기 내용만 있다.
        val written = mvc.perform(authenticated(json(post(reviews(met)), metBody(listOf("COMFORTABLE"), "받은 회원의 글")), RECEIVER)).andReturn().response
        assertThat(written.status).isEqualTo(201)
        val afterWriting = mvc.perform(authenticated(get(reviews(met)), RECEIVER)).andReturn().response
        fixture.clock.now = CLOSES_AT.plusSeconds(86_400 * 30)
        val afterDeadline = mvc.perform(authenticated(get(reviews(met)), RECEIVER)).andReturn().response
        listOf(written, afterWriting, afterDeadline).forEach { response ->
            val data = mapper.readTree(response.contentAsByteArray)["data"]

            assertShape(data)
            assertThat(data["myReview"]["comment"].asText()).isEqualTo("받은 회원의 글")
            assertThat(data["myReview"]["keywords"].map { it.asText() }).containsExactly("COMFORTABLE")
            assertThat(data["counterpartReview"]["status"].asText()).isEqualTo("WRITTEN")
            assertThat(response.contentAsString).doesNotContain(SECRET, "CLEAR_EXPLANATION", "INDUSTRY_INSIGHT")
        }
        // 신청한 회원에게도 받은 회원의 글은 없다.
        val asRequester = mvc.perform(authenticated(get(reviews(met)), REQUESTER)).andReturn().response
        assertThat(asRequester.contentAsString).contains(SECRET).doesNotContain("받은 회원의 글", "COMFORTABLE")
    }

    @Test
    fun `OpenAPI 스펙에 경로와 요청 응답 필드와 오류 응답이 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect { assertThat(it.response.status).isEqualTo(200) }.andReturn().response.contentAsString)
        val paths = document["paths"]
        val schemas = document["components"]["schemas"]

        assertThat(paths.fieldNames().asSequence().toList()).containsExactly(REVIEWS)
        assertThat(paths[REVIEWS].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("get", "post")
        val operations = mapOf("status" to paths[REVIEWS]["get"], "write" to paths[REVIEWS]["post"])
        operations.forEach { (name, operation) ->
            assertThat(operation["operationId"].asText()).describedAs(name).doesNotContainPattern("-[A-Za-z0-9_]+$")
            // 로그인한 회원 ID 는 파라미터로 드러나지 않고 경로의 신청 ID 만 있다.
            assertThat(operation["parameters"].map { it["name"].asText() }).describedAs(name).containsExactly("requestId")
            val requestId = operation["parameters"].single()
            assertThat(requestId["in"].asText()).isEqualTo("path")
            assertThat(requestId["required"].asBoolean()).isTrue()
            assertThat(requestId["schema"]["type"].asText()).isEqualTo("integer")
            assertThat(requestId["schema"]["format"].asText()).isEqualTo("int64")
            listOf("400", "401", "403", "404", "409").forEach { status ->
                assertThat(ref(operation, status)).describedAs("$name $status").isEqualTo("#/components/schemas/CustomResponseVoid")
            }
        }
        // 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(responseCodes(operations.getValue("status"))).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409", "500")
        assertThat(responseCodes(operations.getValue("write"))).containsExactlyInAnyOrder("201", "400", "401", "403", "404", "409", "500")
        assertThat(ref(operations.getValue("status"), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatReviewStatusResponse")
        assertThat(ref(operations.getValue("write"), "201")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatReviewStatusResponse")

        // 요청 본문
        assertThat(operations.getValue("status").path("requestBody").isMissingNode).isTrue()
        val body = operations.getValue("write")["requestBody"]
        assertThat(body["required"].asBoolean()).isTrue()
        assertThat(body["content"]["application/json"]["schema"]["\$ref"].asText()).isEqualTo("#/components/schemas/CoffeeChatReviewWriteRequest")
        val request = schemas["CoffeeChatReviewWriteRequest"]
        assertThat(request["properties"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("type", "keywords", "comment")
        assertThat(request["required"].map { it.asText() }).containsExactly("type")
        assertThat(request["properties"]["type"]["enum"].map { it.asText() }).containsExactly("MET", "NO_SHOW")
        assertThat(request["properties"]["keywords"]["type"].asText()).isEqualTo("array")
        assertThat(request["properties"]["keywords"]["nullable"].asBoolean()).isTrue()
        assertThat(request["properties"]["keywords"]["items"]["enum"].map { it.asText() }).containsExactlyElementsOf(KEYWORDS)
        assertThat(request["properties"]["comment"]["type"].asText()).isEqualTo("string")
        assertThat(request["properties"]["comment"]["nullable"].asBoolean()).isTrue()

        // 응답 본문
        val status = schemas["CoffeeChatReviewStatusResponse"]["properties"]
        assertThat(status.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATUS_FIELDS.toTypedArray())
        assertThat(status["requestId"]["format"].asText()).isEqualTo("int64")
        listOf("writableFrom", "writableUntil").forEach {
            assertThat(status[it]["format"].asText()).describedAs(it).isEqualTo("date-time")
        }
        assertThat(status["writable"]["type"].asText()).isEqualTo("boolean")
        assertThat(status["myReview"]["\$ref"].asText()).endsWith("/CoffeeChatMyReviewResponse")
        assertThat(status["counterpartReview"]["\$ref"].asText()).endsWith("/CoffeeChatCounterpartReviewResponse")
        val mine = schemas["CoffeeChatMyReviewResponse"]["properties"]
        assertThat(mine.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*MY_REVIEW_FIELDS.toTypedArray())
        assertThat(mine["status"]["enum"].map { it.asText() }).containsExactly("NOT_WRITTEN", "WRITTEN", "EXPIRED")
        assertThat(mine["type"]["enum"].map { it.asText() }).containsExactly("MET", "NO_SHOW")
        assertThat(mine["keywords"]["type"].asText()).isEqualTo("array")
        assertThat(mine["keywords"]["items"]["enum"].map { it.asText() }).containsExactlyElementsOf(KEYWORDS)
        assertThat(mine["writtenAt"]["format"].asText()).isEqualTo("date-time")
        listOf("type", "comment", "writtenAt").forEach {
            assertThat(mine[it]["nullable"].asBoolean()).describedAs(it).isTrue()
        }
        // 상대 후기 스키마에는 상태와 작성 시각뿐이다. 내용을 담을 필드가 없다.
        val counterpart = schemas["CoffeeChatCounterpartReviewResponse"]["properties"]
        assertThat(counterpart.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*COUNTERPART_REVIEW_FIELDS.toTypedArray())
        assertThat(counterpart["status"]["enum"].map { it.asText() }).containsExactly("NOT_WRITTEN", "WRITTEN", "EXPIRED")
        assertThat(counterpart["writtenAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(counterpart["writtenAt"]["nullable"].asBoolean()).isTrue()
    }

    private fun appointment(): Long = fixture.appointment(REQUESTER, RECEIVER).requireId().value

    private fun write(
        id: Long,
        writer: Long,
        body: String,
    ) {
        data(authenticated(json(post(reviews(id)), body), writer), 201)
    }

    /** 응답 필드 이름이 정해진 그대로다. 상대 후기에는 상태와 작성 시각만 있다. */
    private fun assertShape(data: JsonNode) {
        assertThat(data.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*STATUS_FIELDS.toTypedArray())
        assertThat(data["myReview"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*MY_REVIEW_FIELDS.toTypedArray())
        assertThat(data["counterpartReview"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(*COUNTERPART_REVIEW_FIELDS.toTypedArray())
    }

    /** 두 API 를 인증 정보 없이 만든다. */
    private fun allCalls(id: Long): List<Pair<String, () -> MockHttpServletRequestBuilder>> =
        listOf(
            "status" to { get(reviews(id)) },
            "write" to { json(post(reviews(id)), metBody()) },
            "noShow" to { json(post(reviews(id)), NO_SHOW_BODY) },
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
        // 컨트롤러가 돌려준 CustomResponse 의 상태(200, 201)를 HTTP 상태로 옮긴다.
        CustomResponseStatusAspect::class,
        CoffeeChatReviewQueryController::class,
        CoffeeChatReviewCommandController::class,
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

        @Bean fun fixture(): CoffeeChatReviewTestFixture = CoffeeChatReviewTestFixture()

        @Bean
        fun coffeeChatReviewQueryService(fixture: CoffeeChatReviewTestFixture): CoffeeChatReviewQueryService = fixture.queryService

        @Bean
        fun coffeeChatReviewCommandService(fixture: CoffeeChatReviewTestFixture): CoffeeChatReviewCommandService = fixture.commandService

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
        const val REVIEWS = "/v1/coffee-chats/requests/{requestId}/reviews"
        const val REQUESTER = 1L
        const val RECEIVER = 2L
        const val STRANGER = 3L
        const val SECRET = "상대에게만 남긴 비밀 한 줄"
        const val NO_SHOW_BODY = """{"type":"NO_SHOW"}"""

        val KEYWORDS = listOf("NEW_PERSPECTIVE", "WELL_PREPARED", "COMFORTABLE", "CLEAR_EXPLANATION", "INDUSTRY_INSIGHT")
        val STATUS_FIELDS = listOf("requestId", "writableFrom", "writableUntil", "writable", "myReview", "counterpartReview")
        val MY_REVIEW_FIELDS = listOf("status", "type", "keywords", "comment", "writtenAt")
        val COUNTERPART_REVIEW_FIELDS = listOf("status", "writtenAt")

        fun reviews(requestId: Any): String = "/v1/coffee-chats/requests/$requestId/reviews"

        fun metBody(
            keywords: List<String> = listOf("COMFORTABLE"),
            comment: String? = null,
        ): String =
            """{"type":"MET","keywords":[${keywords.joinToString(",") { "\"$it\"" }}]""" +
                (comment?.let { ""","comment":"$it"""" } ?: "") + "}"
    }
}
