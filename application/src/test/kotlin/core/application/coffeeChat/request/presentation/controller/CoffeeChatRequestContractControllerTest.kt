package core.application.coffeeChat.request.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.deeper.presentation.controller.CoffeeChatDeeperQueryController
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.REQUEST_KEY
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.net.URLEncoder

/**
 * 커피챗 신청 API 의 경로·권한·JSON 필드 이름·오류 코드·OpenAPI 스펙이 의도와 다르게 바뀌는 것을 막는다.
 * 컨트롤러와 서비스, 신청 가능 여부 판정, 알림 기록은 실제 구현이고 저장소만 Fake 다.
 * 디퍼 명함 상세 컨트롤러를 함께 올려, 신청 뒤 화면의 신청 가능 여부가 같은 판정으로 바뀌는지도 본다.
 */
@SpringJUnitConfig(CoffeeChatRequestContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatRequestContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatRequestTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.deeper(1)
        fixture.deeper(2, part = MemberPart.DESIGN)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `커피챗 신청 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatRequestCommandController::class.java))
            .containsExactly("POST /v1/coffee-chats/requests hasAuthority('read:member')")
    }

    @Test
    fun `로그인하지 않으면 401 이고 아무것도 만들지 않는다`() {
        mvc.perform(json(body()))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("GLOBAL-401-01"))

        assertNothingCreated()
    }

    @Test
    fun `회원 조회 권한이 없는 토큰은 403 이고 서비스에 닿지 않는다`() {
        // 현재 기수 역할이 없으면 read:member 가 없다(이전 기수만 소속, 승인 대기, 역할 미배정, 활동 정지·종료).
        listOf(emptyArray(), arrayOf("read:session", "create:attendance")).forEach { authorities ->
            mvc.perform(authenticated(json(body()), authorities = authorities))
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("GLOBAL-403-01"))
        }

        assertNothingCreated()
    }

    @Test
    fun `권한이 있어도 현재 기수 활동 회원이 아니면 MEMBER-404-04 다`() {
        // 토큰의 권한은 발급 시점 기준이라, 그 뒤 자격을 잃은 회원은 서비스의 자격 확인에서 걸러진다.
        val suspended = fixture.deeper(3)
        fixture.deepers.loseEligibility(suspended)

        mvc.perform(authenticated(json(body()), actorMemberId = 3))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("MEMBER-404-04"))

        assertNothingCreated()
    }

    @Test
    fun `신청하면 201 과 신청 완료 화면에 필요한 값을 돌려주고 오픈채팅 링크는 내보내지 않는다`() {
        val response = mvc.perform(authenticated(json(body()))).andExpect(status().isCreated).andReturn().response
        val root = mapper.readTree(response.contentAsByteArray)

        assertThat(root["code"].asText()).isEqualTo("GLOBAL-201-01")
        assertThat(root["status"].asText()).isEqualTo("CREATED")
        val data = root["data"]
        assertThat(data.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(
                "requestId",
                "status",
                "requestedAt",
                "responseDueAt",
                "receiver",
                "firstProposedAt",
                "secondProposedAt",
                "place",
                "story",
            )
        assertThat(data["requestId"].asLong()).isEqualTo(fixture.requests.all().single().requireId().value)
        assertThat(data["status"].asText()).isEqualTo("PENDING")
        assertThat(data["requestedAt"].asText()).isEqualTo("2026-12-29T03:00:00Z")
        assertThat(data["responseDueAt"].asText()).isEqualTo("2027-01-05T03:00:00Z")
        assertThat(data["firstProposedAt"].asText()).isEqualTo("2027-01-04T10:00:00Z")
        assertThat(data["secondProposedAt"].asText()).isEqualTo("2027-01-04T11:00:00Z")
        assertThat(data["story"].asText()).isEqualTo(STORY)
        assertThat(data["receiver"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("memberId", "name", "part")
        assertThat(data["receiver"]["memberId"].asLong()).isEqualTo(2L)
        assertThat(data["receiver"]["name"].asText()).isEqualTo("디퍼2")
        assertThat(data["receiver"]["part"].asText()).isEqualTo("DESIGN")
        assertThat(data["place"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(data["place"]["name"].asText()).isEqualTo(PLACE_NAME)
        assertThat(data["place"]["address"].asText()).isEqualTo(PLACE_ADDRESS)
        assertThat(data["place"]["naverMapUrl"].asText()).isEqualTo(PLACE_MAP_URL)
        // 저장은 했지만 응답 본문 어디에도 링크가 없다.
        assertThat(fixture.requests.all().single().openChatUrl.value).isEqualTo(OPEN_CHAT_URL)
        assertThat(response.contentAsString).doesNotContain("open.kakao.com", "openChatUrl", "sAbCdEfg")
    }

    @Test
    fun `같은 요청 키의 재전송은 200 으로 처음 신청을 돌려주고 내용이 다르면 409 다`() {
        val created = data(authenticated(json(body(requestKey = REQUEST_KEY))), expectedStatus = 201)

        val replayed = mvc.perform(authenticated(json(body(requestKey = REQUEST_KEY)))).andExpect(status().isOk).andReturn().response
        val replayedRoot = mapper.readTree(replayed.contentAsByteArray)

        assertThat(replayedRoot["code"].asText()).isEqualTo("GLOBAL-200-01")
        assertThat(replayedRoot["data"]).isEqualTo(created)
        assertThat(replayed.contentAsString).doesNotContain("open.kakao.com")
        assertThat(fixture.requests.all()).hasSize(1)
        assertThat(fixture.inbox.all()).hasSize(2)

        // 상태가 바뀐 뒤에도 같은 신청을 돌려준다. status 만 지금 값이다.
        fixture.requests.changeStatus(
            fixture.requests.all().single().requireId(),
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestTestFixture.NOW.plusSeconds(60),
        )
        val afterRejected = data(authenticated(json(body(requestKey = REQUEST_KEY))), expectedStatus = 200)
        assertThat(afterRejected["requestId"]).isEqualTo(created["requestId"])
        assertThat(afterRejected["status"].asText()).isEqualTo("REJECTED")

        mvc.perform(authenticated(json(body(requestKey = REQUEST_KEY, story = "다른 이야기"))))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COFFEE_CHAT_REQUEST-409-06"))
        // 같은 키로 없는 상대를 적어 보내도 404 가 아니라 409 다. 키가 없으면 404 다.
        expectError(body(requestKey = REQUEST_KEY, receiverMemberId = "999"), 409, "COFFEE_CHAT_REQUEST-409-06")
        expectError(body(receiverMemberId = "999"), 404, "COFFEE_CHAT_REQUEST-404-01")
        assertThat(fixture.requests.all()).hasSize(1)
    }

    @Test
    fun `장소 검색 결과의 값을 그대로 보내면 201 이고 보낸 값 그대로 돌려준다`() {
        // 장소 검색 응답의 세 형태: 공급자의 http 링크, 상호를 URL 인코딩한 대체 주소, 주소가 빈 장소.
        (3L..4L).forEach { fixture.deeper(it) }
        val encodedName = URLEncoder.encode("카페 & 베이커리 #1", Charsets.UTF_8)
        val searchResults =
            listOf(
                Triple("커피빈 강남역점", "서울 강남구 강남대로 396", "http://www.coffeebean.co.kr"),
                Triple("카페 & 베이커리 #1", "서울 강남구 테헤란로 1", "https://map.naver.com/p/search/$encodedName"),
                Triple("이름만 있는 장소", "", "https://map.naver.com/p/search/이름만있는장소"),
            )

        searchResults.forEachIndexed { index, (name, address, mapUrl) ->
            val requestBody =
                body(receiverMemberId = (2 + index).toString(), placeName = name, placeAddress = address, placeMapUrl = mapUrl)

            val place = data(authenticated(json(requestBody)), expectedStatus = 201)["place"]

            assertThat(place["name"].asText()).isEqualTo(name)
            assertThat(place["address"].asText()).isEqualTo(address)
            assertThat(place["naverMapUrl"].asText()).isEqualTo(mapUrl)
        }
        assertThat(fixture.requests.all().map { it.place.address }).containsExactly("서울 강남구 강남대로 396", "서울 강남구 테헤란로 1", "")
    }

    @Test
    fun `입력 오류는 종류별 400 오류 코드로 응답한다`() {
        mapOf(
            body(story = "") to "COFFEE_CHAT_REQUEST-400-01",
            body(story = "   ") to "COFFEE_CHAT_REQUEST-400-01",
            body(story = "가".repeat(301)) to "COFFEE_CHAT_REQUEST-400-01",
            body(first = "2027-01-04T19:00:00") to "COFFEE_CHAT_REQUEST-400-02",
            body(second = "내일") to "COFFEE_CHAT_REQUEST-400-02",
            body(first = "2027-01-04T19:10:00+09:00") to "COFFEE_CHAT_REQUEST-400-03",
            body(first = MONDAY_19, second = MONDAY_19) to "COFFEE_CHAT_REQUEST-400-04",
            body(first = "2026-12-28T19:00:00+09:00") to "COFFEE_CHAT_REQUEST-400-05",
            body(placeName = " ") to "COFFEE_CHAT_REQUEST-400-06",
            body(placeAddress = "가".repeat(256)) to "COFFEE_CHAT_REQUEST-400-06",
            body(placeMapUrl = "ftp://map.naver.com/p/search/cafe") to "COFFEE_CHAT_REQUEST-400-07",
            body(placeMapUrl = "https://user@map.naver.com/p/search/cafe") to "COFFEE_CHAT_REQUEST-400-07",
            body(placeMapUrl = "https://map.naver.com/p/search/ca fe") to "COFFEE_CHAT_REQUEST-400-07",
            body(placeMapUrl = "https://map.naver.com/" + "a".repeat(979)) to "COFFEE_CHAT_REQUEST-400-07",
            // 오픈채팅 주소는 장소 링크 자리에 넣을 수 없다.
            body(placeMapUrl = OPEN_CHAT_URL) to "COFFEE_CHAT_REQUEST-400-07",
            body(placeMapUrl = "https://OPEN.KAKAO.COM/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-07",
            // JSON 의 \ud83d 는 짝이 없는 서로게이트다. 저장하기 전에 필드별 오류로 거절한다.
            body(story = "안녕하세요\\ud83d") to "COFFEE_CHAT_REQUEST-400-01",
            body(placeName = "카페\\ud83d") to "COFFEE_CHAT_REQUEST-400-06",
            body(placeAddress = "\\ude00서울") to "COFFEE_CHAT_REQUEST-400-06",
            body(placeMapUrl = "https://map.naver.com/p/search/\\ud83d") to "COFFEE_CHAT_REQUEST-400-07",
            body(openChatUrl = "https://open.kakao.com.evil.com/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "http://open.kakao.com/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "https://user@open.kakao.com/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "https://open.kakao.com:443/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "https://OPEN.KAKAO.COM/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "https://open.kakao.com./o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = "https://open.kakao.com/o/sAbCdEfg\\n") to "COFFEE_CHAT_REQUEST-400-08",
            body(openChatUrl = " https://open.kakao.com/o/sAbCdEfg") to "COFFEE_CHAT_REQUEST-400-08",
            body(requestKey = "not-a-uuid") to "COFFEE_CHAT_REQUEST-400-09",
            body(receiverMemberId = "1") to "COFFEE_CHAT_REQUEST-400-10",
        ).forEach { (requestBody, code) ->
            val response = mvc.perform(authenticated(json(requestBody))).andReturn().response
            assertThat(response.status).describedAs(requestBody).isEqualTo(400)
            assertThat(mapper.readTree(response.contentAsByteArray)["code"].asText()).describedAs(requestBody).isEqualTo(code)
        }

        assertNothingCreated()
    }

    @Test
    fun `필수 값이 없거나 타입이 틀린 요청은 GLOBAL-400-01 이다`() {
        val full = mapper.readTree(body()) as ObjectNode
        val missing =
            listOf("receiverMemberId", "story", "firstProposedAt", "secondProposedAt", "place", "openChatUrl").flatMap { field ->
                listOf(
                    full.deepCopy().apply { remove(field) }.toString(),
                    full.deepCopy().apply { putNull(field) }.toString(),
                )
            }
        val broken =
            listOf(
                "{}",
                "",
                "{",
                body(receiverMemberId = "0"),
                body(receiverMemberId = "-3"),
                body(receiverMemberId = "\"abc\""),
                body(receiverMemberId = "[2]"),
                body(receiverMemberId = "true"),
                body(first = "[\"$MONDAY_19\"]").replace("\"[", "[").replace("]\"", "]"),
                """{"receiverMemberId":2,"story":"$STORY","firstProposedAt":"$MONDAY_19","secondProposedAt":"$MONDAY_20",""" +
                    """"place":{"name":"$PLACE_NAME","address":"$PLACE_ADDRESS"},"openChatUrl":"$OPEN_CHAT_URL"}""",
                """{"receiverMemberId":2,"story":"$STORY","firstProposedAt":"$MONDAY_19","secondProposedAt":"$MONDAY_20",""" +
                    """"place":"$PLACE_NAME","openChatUrl":"$OPEN_CHAT_URL"}""",
            )

        (missing + broken).forEach { requestBody ->
            val response = mvc.perform(authenticated(json(requestBody))).andReturn().response
            assertThat(response.status).describedAs(requestBody).isEqualTo(400)
            assertThat(mapper.readTree(response.contentAsByteArray)["code"].asText())
                .describedAs(requestBody)
                .isEqualTo("GLOBAL-400-01")
        }

        assertNothingCreated()
    }

    @Test
    fun `상대와 신청 이력 때문에 받을 수 없는 신청은 404 와 409 오류 코드로 응답한다`() {
        fixture.deeper(3, open = false)
        (4L..7L).forEach { fixture.deeper(it) }

        // 없는 회원과 자격 없는 회원은 같은 코드다.
        expectError(body(receiverMemberId = "999"), 404, "COFFEE_CHAT_REQUEST-404-01")
        expectError(body(receiverMemberId = "3"), 409, "COFFEE_CHAT_REQUEST-409-01")
        expectError(body(first = "2027-01-05T19:00:00+09:00"), 409, "COFFEE_CHAT_REQUEST-409-05")
        assertNothingCreated()

        data(authenticated(json(body())), expectedStatus = 201)
        expectError(body(), 409, "COFFEE_CHAT_REQUEST-409-03")
        data(authenticated(json(body(receiverMemberId = "4"))), expectedStatus = 201)
        data(authenticated(json(body(receiverMemberId = "5"))), expectedStatus = 201)
        expectError(body(receiverMemberId = "6"), 409, "COFFEE_CHAT_REQUEST-409-02")

        fixture.existingRequest(
            requesterId = 7,
            receiverId = 2,
            status = CoffeeChatRequestStatus.REJECTED,
            statusChangedAt = CoffeeChatRequestTestFixture.NOW.minusSeconds(60),
        )
        expectError(body(), 409, "COFFEE_CHAT_REQUEST-409-04", actorMemberId = 7)
    }

    @Test
    fun `명함이 없는 신청자는 409-15 이고 명함이 없는 상대는 404-01 이며 활성 기수가 없으면 COHORT-404-1 이다`() {
        fixture.deeper(3, card = false)

        expectError(body(), 409, "COFFEE_CHAT_REQUEST-409-15", actorMemberId = 3)
        expectError(body(receiverMemberId = "3"), 404, "COFFEE_CHAT_REQUEST-404-01")
        assertNothingCreated()

        fixture.deepers.deactivateAllCohorts()
        expectError(body(), 404, "COHORT-404-1")
        assertNothingCreated()
    }

    @Test
    fun `후보 일시에 신청자나 상대의 확정된 커피챗이 있으면 409-16 이고 아무것도 만들지 않는다`() {
        fixture.deeper(3)
        fixture.existingRequest(requesterId = 3, receiverId = 2, status = CoffeeChatRequestStatus.CONFIRMED)

        expectError(body(), 409, "COFFEE_CHAT_REQUEST-409-16")
        assertThat(fixture.requests.all()).hasSize(1)
        assertThat(fixture.inbox.all()).isEmpty()

        // 두 후보 모두 그 약속과 시작 시각이 다르면 만들어진다.
        data(authenticated(json(body(first = MONDAY_20, second = "2027-01-04T20:30:00+09:00"))), expectedStatus = 201)
    }

    @Test
    fun `요청 본문에 다른 신청자 ID 를 넣어도 로그인한 회원의 신청으로 만들어진다`() {
        val withForgedRequester = body().replaceFirst("{", """{"requesterMemberId":2,"memberId":2,"status":"CONFIRMED",""")

        data(authenticated(json(withForgedRequester), actorMemberId = 1), expectedStatus = 201)

        val saved = fixture.requests.all().single()
        assertThat(saved.requesterId.value).isEqualTo(1L)
        assertThat(saved.receiverId.value).isEqualTo(2L)
        assertThat(saved.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `신청한 뒤 디퍼 명함 상세의 신청 가능 여부가 새 사유로 바뀐다`() {
        assertThat(data(authenticated(get("$DEEPERS/2")), expectedStatus = 200)["requestEligibility"]["requestable"].asBoolean())
            .isTrue()

        data(authenticated(json(body())), expectedStatus = 201)

        val eligibility = data(authenticated(get("$DEEPERS/2")), expectedStatus = 200)["requestEligibility"]
        assertThat(eligibility["requestable"].asBoolean()).isFalse()
        assertThat(eligibility["blockReason"].asText()).isEqualTo("ALREADY_PENDING_TO_TARGET")
        assertThat(eligibility["reapplyAvailableAt"].isNull).isTrue()

        // 거절되면 재신청 가능 시각이 함께 나간다.
        val rejectedAt = CoffeeChatRequestTestFixture.NOW.plusSeconds(60)
        fixture.requests.changeStatus(fixture.requests.all().single().requireId(), CoffeeChatRequestStatus.REJECTED, rejectedAt)
        val afterRejected = data(authenticated(get("$DEEPERS/2")), expectedStatus = 200)["requestEligibility"]
        assertThat(afterRejected["blockReason"].asText()).isEqualTo("REAPPLY_COOLDOWN")
        assertThat(afterRejected["reapplyAvailableAt"].asText()).isEqualTo("2027-01-05T03:01:00Z")
    }

    @Test
    fun `OpenAPI 스펙에 경로와 요청 응답 필드와 오류 응답이 그대로 드러난다`() {
        val document = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val operation = document["paths"][REQUESTS]["post"]

        assertThat(document["paths"][REQUESTS].fieldNames().asSequence().toList()).containsExactly("post")
        assertThat(operation["operationId"].asText()).doesNotContainPattern("-[A-Za-z0-9_]+$")
        assertThat(operation.path("parameters").isMissingNode).isTrue()
        assertThat(operation["requestBody"]["required"].asBoolean()).isTrue()
        assertThat(operation["requestBody"]["content"]["application/json"]["schema"]["\$ref"].asText())
            .isEqualTo("#/components/schemas/CoffeeChatRequestCreateRequest")
        // 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        assertThat(operation["responses"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("200", "201", "400", "401", "403", "404", "409", "500")
        listOf("200", "201").forEach { status ->
            assertThat(ref(operation, status)).isEqualTo("#/components/schemas/CustomResponseCoffeeChatRequestCreateResponse")
        }
        listOf("400", "401", "403", "404", "409").forEach { status ->
            assertThat(ref(operation, status)).isEqualTo("#/components/schemas/CustomResponseVoid")
        }
        // 오류 코드가 문서에 빠짐없이 적혀 있다.
        assertThat(operation["responses"]["400"]["description"].asText())
            .contains((1..10).map { "COFFEE_CHAT_REQUEST-400-%02d".format(it) })
        assertThat(operation["responses"]["404"]["description"].asText()).contains("MEMBER-404-04", "COFFEE_CHAT_REQUEST-404-01")
        assertThat(operation["responses"]["409"]["description"].asText())
            .contains((1..6).map { "COFFEE_CHAT_REQUEST-409-%02d".format(it) })
        assertThat(operation["responses"]["401"]["description"].asText())
            .contains("인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)")
            .contains("계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리")

        // 재전송 응답에서 지금 값으로 나가는 것(상태, 상대의 이름·파트)과 이력 제한의 범위를 사실대로 적는다.
        assertThat(operation["description"].asText())
            .contains("receiver 의 이름·파트는 지금의 프로필")
            .contains("기수와 무관하게 내가 보낸 신청 전체")

        val schemas = document["components"]["schemas"]
        val request = schemas["CoffeeChatRequestCreateRequest"]
        assertThat(request["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(
                "receiverMemberId",
                "story",
                "firstProposedAt",
                "secondProposedAt",
                "place",
                "openChatUrl",
                "requestKey",
            )
        assertThat(request["required"].map { it.asText() })
            .containsExactlyInAnyOrder("receiverMemberId", "story", "firstProposedAt", "secondProposedAt", "place", "openChatUrl")
        assertThat(request["properties"]["receiverMemberId"]["type"].asText()).isEqualTo("integer")
        listOf("firstProposedAt", "secondProposedAt").forEach { field ->
            assertThat(request["properties"][field]["type"].asText()).isEqualTo("string")
            assertThat(request["properties"][field]["format"].asText()).isEqualTo("date-time")
        }
        assertThat(request["properties"]["place"]["\$ref"].asText()).endsWith("/CoffeeChatRequestPlaceRequest")
        assertThat(schemas["CoffeeChatRequestPlaceRequest"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(schemas["CoffeeChatRequestPlaceRequest"]["required"].map { it.asText() })
            .containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(schemas["CoffeeChatRequestPlaceRequest"]["properties"]["address"]["description"].asText()).contains("0 ~ 255자")
        assertThat(schemas["CoffeeChatRequestPlaceRequest"]["properties"]["naverMapUrl"]["description"].asText())
            .contains("http 또는 https", "1000자 이하", "open.kakao.com")

        val response = schemas["CoffeeChatRequestCreateResponse"]["properties"]
        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder(
                "requestId",
                "status",
                "requestedAt",
                "responseDueAt",
                "receiver",
                "firstProposedAt",
                "secondProposedAt",
                "place",
                "story",
            )
        assertThat(response["status"]["enum"].map { it.asText() }).containsExactly("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        assertThat(response["requestedAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(response["receiver"]["\$ref"].asText()).endsWith("/CoffeeChatRequestMemberResponse")
        assertThat(response["place"]["\$ref"].asText()).endsWith("/CoffeeChatRequestPlaceResponse")
        assertThat(schemas["CoffeeChatRequestMemberResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("memberId", "name", "part")
        assertThat(schemas["CoffeeChatRequestPlaceResponse"]["properties"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        // 오픈채팅 링크는 요청에만 있고 응답 스키마에는 없다.
        assertThat(schemas["CustomResponseCoffeeChatRequestCreateResponse"].toString()).doesNotContain("openChatUrl")
        assertThat(schemas["CoffeeChatRequestCreateResponse"].toString()).doesNotContain("openChatUrl")
    }

    private fun expectError(
        requestBody: String,
        expectedStatus: Int,
        code: String,
        actorMemberId: Long = 1,
    ) {
        val response = mvc.perform(authenticated(json(requestBody), actorMemberId = actorMemberId)).andReturn().response
        assertThat(response.status).describedAs(requestBody).isEqualTo(expectedStatus)
        assertThat(mapper.readTree(response.contentAsByteArray)["code"].asText()).describedAs(requestBody).isEqualTo(code)
    }

    private fun assertNothingCreated() {
        assertThat(fixture.requests.all()).isEmpty()
        assertThat(fixture.inbox.all()).isEmpty()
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

    private fun json(body: String): MockHttpServletRequestBuilder = post(REQUESTS).contentType(MediaType.APPLICATION_JSON).content(body)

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
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @Import(
        // 컨트롤러가 돌려준 CustomResponse 의 상태(201, 200)를 HTTP 상태로 옮긴다.
        CustomResponseStatusAspect::class,
        CoffeeChatRequestCommandController::class,
        // 신청 뒤 명함 화면의 신청 가능 여부가 같은 판정으로 바뀌는지 보려고 함께 올린다.
        CoffeeChatDeeperQueryController::class,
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
        fun coffeeChatRequestCommandService(fixture: CoffeeChatRequestTestFixture): CoffeeChatRequestCommandService = fixture.commandService

        @Bean
        fun coffeeChatDeeperQueryService(fixture: CoffeeChatRequestTestFixture): CoffeeChatDeeperQueryService = fixture.deepers.queryService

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
        const val DEEPERS = "/v1/coffee-chats/deepers"

        /** JSON 요청 본문. [receiverMemberId] 는 JSON 값 그대로 넣는다(숫자, 문자열, 배열 등). */
        fun body(
            receiverMemberId: String = "2",
            story: String = STORY,
            first: String = MONDAY_19,
            second: String = MONDAY_20,
            placeName: String = PLACE_NAME,
            placeAddress: String = PLACE_ADDRESS,
            placeMapUrl: String = PLACE_MAP_URL,
            openChatUrl: String = OPEN_CHAT_URL,
            requestKey: String? = null,
        ): String =
            """{"receiverMemberId":$receiverMemberId,"story":"$story","firstProposedAt":"$first","secondProposedAt":"$second",""" +
                """"place":{"name":"$placeName","address":"$placeAddress","naverMapUrl":"$placeMapUrl"},""" +
                """"openChatUrl":"$openChatUrl"""" +
                (requestKey?.let { ""","requestKey":"$it"""" } ?: "") +
                "}"
    }
}
