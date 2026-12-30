package core.application.coffeeChat.request.presentation.controller

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestDetailResponse
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.CustomResponseStatusAspect
import core.application.common.exception.GlobalExceptionHandler
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.application.support.CoffeeChatMyRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberPart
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
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 내 커피챗 목록(예정된 약속·신청함·히스토리) API 의 경로·권한·파라미터·JSON 필드 이름·오류 코드·OpenAPI 스펙이
 * 의도와 다르게 바뀌는 것을 막는다. 컨트롤러와 서비스는 실제 구현이고 저장소만 Fake 다.
 * 오픈채팅 링크는 예정된 약속에만 나가고, 거절 사유와 이야기는 어느 목록에도 나가지 않는지 응답 원문으로 확인한다.
 * 신청함의 가능한 행동이 같은 신청의 상세 응답과 같은지 보려고 신청 상세와 콕 찌르기 컨트롤러도 함께 올린다.
 */
@SpringJUnitConfig(CoffeeChatMyRequestContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        // 운영 설정과 동일하게 맞춰서 OpenAPI 스펙 회귀를 테스트에서 잡는다.
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CoffeeChatMyRequestContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var fixture: CoffeeChatMyRequestTestFixture

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        fixture.requests.deeper(ME)
        fixture.requests.deeper(OTHER, part = MemberPart.DESIGN)
        fixture.requests.deeper(THIRD, part = null)
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()
    }

    @Test
    fun `내 커피챗 목록 API 경로와 권한은 고정이다`() {
        assertThat(endpoints(CoffeeChatMyRequestQueryController::class.java)).containsExactlyInAnyOrder(
            "GET /v1/coffee-chats/me/requests/upcoming hasAuthority('read:member')",
            "GET /v1/coffee-chats/me/requests/pending hasAuthority('read:member')",
            "GET /v1/coffee-chats/me/requests/history/met hasAuthority('read:member')",
            "GET /v1/coffee-chats/me/requests/history/unmatched hasAuthority('read:member')",
        )
    }

    @Test
    fun `로그인하지 않으면 401 이고 권한이 없으면 403 이며 저장소를 읽지 않는다`() {
        seedEveryList()
        fixture.lists.calls.clear()

        PATHS.forEach { path ->
            expect(get(path), 401, "GLOBAL-401-01", path)
            // 현재 기수 역할이 없으면 read:member 가 없다.
            expect(authenticated(get(path), ME, authorities = arrayOf("read:session")), 403, "GLOBAL-403-01", path)
            expect(authenticated(get(path), ME, authorities = emptyArray()), 403, "GLOBAL-403-01", path)
        }

        assertThat(fixture.lists.calls).isEmpty()
    }

    @Test
    fun `파라미터가 틀리면 400 이고 저장소를 읽지 않는다`() {
        seedEveryList()
        fixture.lists.calls.clear()

        listOf(
            "$UPCOMING?size=0",
            "$UPCOMING?size=51",
            "$UPCOMING?size=abc",
            "$UPCOMING?cursor=!!!",
            "$UPCOMING?cursor=",
            "$PENDING?direction=INBOX",
            "$PENDING?direction=received",
            "$PENDING?size=0",
            "$PENDING?size=51",
            "$PENDING?size=abc",
            "$PENDING?cursor=!!!",
            "$PENDING?cursor=",
            "$MET?month=2026-13",
            "$MET?month=2026-1",
            "$MET?month=202612",
            "$MET?month=9999-01",
            "$MET?size=0",
            "$MET?size=51",
            "$MET?size=1.5",
            "$MET?cursor=abc",
            "$UNMATCHED?size=-1",
            "$UNMATCHED?size=51",
            "$UNMATCHED?size=abc",
            "$UNMATCHED?cursor=abc",
        ).forEach { path -> expect(authenticated(get(path), ME), 400, "GLOBAL-400-01", path) }

        assertThat(fixture.lists.calls).isEmpty()
    }

    @Test
    fun `파라미터를 생략하면 전체 방향과 첫 페이지와 크기 20 이고 경계값 1 과 50 은 받는다`() {
        repeat(21) { confirmed(ME, OTHER, NOW.minus(Duration.ofDays(1L + it))) }
        repeat(21) { confirmed(ME, OTHER, NOW.plus(Duration.ofDays(1L + it))) }
        repeat(21) { pending(ME, OTHER, NOW.minusSeconds(100L + it)) }
        repeat(21) { closed(CoffeeChatRequestStatus.REJECTED, ME, OTHER, NOW.minusSeconds(100L + it)) }

        mapOf(
            UPCOMING to "appointments",
            PENDING to "requests",
            MET to "appointments",
            UNMATCHED to "requests",
        ).forEach { (path, items) ->
            val default = data(authenticated(get(path), ME))
            assertThat(default[items]).describedAs(path).hasSize(20)
            assertThat(default["hasNext"].asBoolean()).describedAs(path).isTrue()
            assertThat(default["nextCursor"].asText()).describedAs(path).matches("[A-Za-z0-9_-]+")

            val next = data(authenticated(get(path).param("cursor", default["nextCursor"].asText()), ME))
            assertThat(next[items]).describedAs(path).hasSize(1)
            assertThat(next["hasNext"].asBoolean()).describedAs(path).isFalse()
            assertThat(next["nextCursor"].isNull).describedAs(path).isTrue()

            assertThat(data(authenticated(get("$path?size=1"), ME))[items]).describedAs(path).hasSize(1)
            assertThat(data(authenticated(get("$path?size=50"), ME))[items]).describedAs(path).hasSize(21)
        }
        assertThat(data(authenticated(get(PENDING), ME))["counts"]["all"].asLong()).isEqualTo(21)
        // 예정된 약속의 건수는 페이지와 무관한 전체 수이고, 페이지를 이어도 시작 시각이 이른 순이 유지된다.
        val firstUpcoming = data(authenticated(get("$UPCOMING?size=20"), ME))
        val lastUpcoming = data(authenticated(get(UPCOMING).param("cursor", firstUpcoming["nextCursor"].asText()), ME))
        assertThat(listOf(firstUpcoming, lastUpcoming).map { it["totalCount"].asLong() }).containsOnly(21L)
        val upcomingStarts = (firstUpcoming["appointments"] + lastUpcoming["appointments"]).map { it["confirmedStartAt"].asText() }
        assertThat(upcomingStarts).hasSize(21).doesNotHaveDuplicates().isSorted()
        assertThat(data(authenticated(get("$UPCOMING?size="), ME))["appointments"]).hasSize(20)
        assertThat(data(authenticated(get("$PENDING?direction=ALL"), ME))["requests"]).hasSize(20)
        assertThat(data(authenticated(get("$PENDING?direction=RECEIVED"), ME))["requests"]).isEmpty()
        assertThat(data(authenticated(get("$PENDING?direction=SENT&size=50"), ME))["requests"]).hasSize(21)
        // 값이 빈 direction·size·month 는 생략한 것과 같다.
        assertThat(data(authenticated(get("$PENDING?direction=&size="), ME))["requests"]).hasSize(20)
        assertThat(data(authenticated(get("$MET?month="), ME))["totalCount"].asLong()).isEqualTo(21)
    }

    @Test
    fun `예정된 약속 응답에는 약속된 필드만 있고 당사자에게 오픈채팅 링크가 나간다`() {
        val id = confirmed(OTHER, ME, Instant.parse("2027-01-04T10:00:00Z"))

        val response = data(authenticated(get(UPCOMING), ME))

        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("totalCount", "appointments", "hasNext", "nextCursor")
        assertThat(response["totalCount"].asLong()).isEqualTo(1)
        assertThat(response["hasNext"].asBoolean()).isFalse()
        assertThat(response["nextCursor"].isNull).isTrue()
        val item = response["appointments"].single()
        assertThat(item.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*UPCOMING_FIELDS.toTypedArray())
        assertThat(item["requestId"].asLong()).isEqualTo(id)
        // 시각은 UTC ISO-8601 문자열이다.
        assertThat(item["confirmedStartAt"].asText()).isEqualTo("2027-01-04T10:00:00Z")
        assertThat(item["direction"].asText()).isEqualTo("RECEIVED")
        assertCounterpart(item["counterpart"], OTHER, "디퍼2", "DESIGN")
        assertPlace(item["place"])
        assertThat(item["openChatUrl"].asText()).isEqualTo(OPEN_CHAT_URL)
        assertThat(raw(UPCOMING, ME)).doesNotContain(STORY, "story", "reject")
    }

    @Test
    fun `신청함 응답에는 약속된 필드만 있고 링크와 이야기와 거절 사유는 없다`() {
        val sent = pending(ME, OTHER, Instant.parse("2026-12-29T02:00:00Z"))
        val received = pending(THIRD, ME, Instant.parse("2026-12-29T02:30:00Z"))

        val response = data(authenticated(get(PENDING), ME))

        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("counts", "requests", "hasNext", "nextCursor")
        assertThat(response["counts"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("all", "received", "sent")
        assertThat(response["counts"]["all"].asLong()).isEqualTo(2)
        assertThat(response["counts"]["received"].asLong()).isEqualTo(1)
        assertThat(response["counts"]["sent"].asLong()).isEqualTo(1)
        assertThat(response["hasNext"].asBoolean()).isFalse()
        assertThat(response["nextCursor"].isNull).isTrue()
        assertThat(response["requests"].map { it["requestId"].asLong() }).containsExactly(received, sent)
        val receivedItem = response["requests"][0]
        assertThat(receivedItem.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*PENDING_FIELDS.toTypedArray())
        assertThat(receivedItem["direction"].asText()).isEqualTo("RECEIVED")
        assertThat(receivedItem["currentResponder"].asBoolean()).isTrue()
        assertThat(receivedItem["availableActions"].map { it.asText() }).containsExactly("ACCEPT", "REJECT")
        assertThat(receivedItem["viewedByReceiver"].asBoolean()).isFalse()
        assertThat(receivedItem["requestedAt"].asText()).isEqualTo("2026-12-29T02:30:00Z")
        assertThat(receivedItem["currentRound"].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("roundNo", "firstProposedAt", "secondProposedAt", "responseDueAt")
        assertThat(receivedItem["currentRound"]["roundNo"].asInt()).isEqualTo(1)
        assertThat(receivedItem["currentRound"]["firstProposedAt"].asText()).isEqualTo("2027-01-04T10:00:00Z")
        assertThat(receivedItem["currentRound"]["secondProposedAt"].asText()).isEqualTo("2027-01-04T11:00:00Z")
        assertThat(receivedItem["currentRound"]["responseDueAt"].asText()).isEqualTo("2027-01-05T02:30:00Z")
        // 파트가 없는 회원은 part 가 null 이다.
        assertThat(receivedItem["counterpart"].fieldNames().asSequence().toList()).containsExactlyInAnyOrder("memberId", "name", "part")
        assertThat(receivedItem["counterpart"]["memberId"].asLong()).isEqualTo(THIRD)
        assertThat(receivedItem["counterpart"]["part"].isNull).isTrue()
        val sentItem = response["requests"][1]
        assertThat(sentItem["direction"].asText()).isEqualTo("SENT")
        assertThat(sentItem["currentResponder"].asBoolean()).isFalse()
        assertThat(sentItem["availableActions"].map { it.asText() }).containsExactly("WITHDRAW")
        assertCounterpart(sentItem["counterpart"], OTHER, "디퍼2", "DESIGN")
        assertThat(raw(PENDING, ME)).doesNotContain("open.kakao", "openChatUrl", STORY, "story", "reject", PLACE_NAME)
    }

    @Test
    fun `신청함의 가능한 행동은 같은 신청의 상세 응답과 같고 48시간이 된 순간부터 콕 찌르기가 내려간다`() {
        val sent = pending(ME, OTHER, NOW)
        val received = pending(OTHER, ME, NOW)
        val nudgeAt = NOW.plus(Duration.ofHours(48))

        fixture.clock.now = nudgeAt.minus(1, ChronoUnit.MICROS)
        assertActions(ME, sent, "WITHDRAW")
        assertActions(ME, received, "ACCEPT", "REJECT")

        fixture.clock.now = nudgeAt
        assertActions(ME, sent, "WITHDRAW", "NUDGE")
        // 받은 신청에는 없다. 그 신청을 보낸 회원의 신청함에는 있다.
        assertActions(ME, received, "ACCEPT", "REJECT")
        assertActions(OTHER, received, "WITHDRAW", "NUDGE")
        assertActions(OTHER, sent, "ACCEPT", "REJECT")

        val state = data(authenticated(post("$REQUESTS/$sent/nudge"), ME))
        assertThat(state["availableActions"].map { it.asText() }).containsExactly("WITHDRAW")

        // 찌른 신청에서만 빠진다.
        assertActions(ME, sent, "WITHDRAW")
        assertActions(OTHER, received, "WITHDRAW", "NUDGE")
    }

    @Test
    fun `응답이 끝났거나 기한이 지난 신청은 신청함에 없고 상세 응답의 가능한 행동도 비어 있다`() {
        val rejected = pending(ME, OTHER, NOW)
        val overdue = pending(ME, THIRD, NOW)
        fixture.clock.now = NOW.plus(Duration.ofHours(48))
        assertActions(ME, rejected, "WITHDRAW", "NUDGE")
        assertActions(ME, overdue, "WITHDRAW", "NUDGE")

        fixture.requests.responseService.reject(
            MemberId(OTHER),
            CoffeeChatRequestId(rejected),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.SCHEDULE_MISMATCH, detail = null),
        )
        fixture.clock.now = NOW.plus(Duration.ofDays(7))

        assertThat(data(authenticated(get(PENDING), ME))["requests"]).isEmpty()
        listOf(rejected, overdue).forEach { id ->
            assertThat(data(authenticated(get("$REQUESTS/$id"), ME))["availableActions"]).describedAs("request $id").isEmpty()
        }
    }

    @Test
    fun `만남 기록 응답에는 약속된 필드만 있고 오픈채팅 링크는 없다`() {
        val december = confirmed(ME, OTHER, Instant.parse("2026-12-20T10:00:00Z"))
        confirmed(THIRD, ME, Instant.parse("2026-11-20T10:00:00Z"))

        val response = data(authenticated(get("$MET?month=2026-12"), ME))

        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("metCount", "totalCount", "appointments", "hasNext", "nextCursor")
        assertThat(response["metCount"].asLong()).isEqualTo(2)
        assertThat(response["totalCount"].asLong()).isEqualTo(1)
        assertThat(response["hasNext"].asBoolean()).isFalse()
        assertThat(response["nextCursor"].isNull).isTrue()
        val item = response["appointments"].single()
        assertThat(item.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*MET_FIELDS.toTypedArray())
        assertThat(item["requestId"].asLong()).isEqualTo(december)
        assertThat(item["confirmedStartAt"].asText()).isEqualTo("2026-12-20T10:00:00Z")
        assertThat(item["direction"].asText()).isEqualTo("SENT")
        assertCounterpart(item["counterpart"], OTHER, "디퍼2", "DESIGN")
        assertPlace(item["place"])
        assertThat(raw(MET, ME)).doesNotContain("open.kakao", "openChatUrl", STORY, "story", "reject")
    }

    @Test
    fun `성사되지 않은 신청 응답에는 약속된 필드만 있고 거절 사유와 링크는 없다`() {
        val rejected = pending(ME, OTHER, Instant.parse("2026-12-29T02:00:00Z"))
        fixture.requests.responseService.reject(
            MemberId(OTHER),
            CoffeeChatRequestId(rejected),
            CoffeeChatRequestRejectRequest(reason = CoffeeChatRejectReason.CUSTOM, detail = REJECT_DETAIL),
        )
        val withdrawn = closed(CoffeeChatRequestStatus.WITHDRAWN, THIRD, ME, Instant.parse("2026-12-28T02:00:00Z"))
        assertThat(fixture.requests.requests.rejections).containsKey(rejected)

        val response = data(authenticated(get(UNMATCHED), ME))

        assertThat(response.fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("totalCount", "requests", "hasNext", "nextCursor")
        assertThat(response["totalCount"].asLong()).isEqualTo(2)
        assertThat(response["requests"].map { it["requestId"].asLong() }).containsExactly(rejected, withdrawn)
        val rejectedItem = response["requests"][0]
        assertThat(rejectedItem.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*UNMATCHED_FIELDS.toTypedArray())
        assertThat(rejectedItem["status"].asText()).isEqualTo("REJECTED")
        assertThat(rejectedItem["direction"].asText()).isEqualTo("SENT")
        assertThat(rejectedItem["currentResponder"].asBoolean()).isFalse()
        assertThat(rejectedItem["requestedAt"].asText()).isEqualTo("2026-12-29T02:00:00Z")
        assertThat(rejectedItem["closedAt"].asText()).isEqualTo("2026-12-29T03:00:00Z")
        assertThat(rejectedItem["reapplyAvailableAt"].asText()).isEqualTo("2027-01-05T03:00:00Z")
        assertCounterpart(rejectedItem["counterpart"], OTHER, "디퍼2", "DESIGN")
        val withdrawnItem = response["requests"][1]
        assertThat(withdrawnItem["status"].asText()).isEqualTo("WITHDRAWN")
        assertThat(withdrawnItem["direction"].asText()).isEqualTo("RECEIVED")
        assertThat(withdrawnItem["closedAt"].asText()).isEqualTo("2026-12-28T02:00:00Z")
        assertThat(withdrawnItem["reapplyAvailableAt"].isNull).isTrue()
        // 거절한 회원 본인에게도 사유는 나가지 않는다.
        listOf(ME, OTHER).forEach { viewer ->
            assertThat(raw(UNMATCHED, viewer))
                .doesNotContain(REJECT_DETAIL, "CUSTOM", "reason", "detail", "open.kakao", "openChatUrl", STORY, "story", PLACE_NAME)
        }
    }

    @Test
    fun `대상이 없으면 200 으로 건수 0 과 빈 배열을 준다`() {
        val upcoming = data(authenticated(get(UPCOMING), ME))
        val pending = data(authenticated(get(PENDING), ME))
        val met = data(authenticated(get(MET), ME))
        val unmatched = data(authenticated(get(UNMATCHED), ME))

        assertThat(upcoming["totalCount"].asLong()).isZero()
        assertThat(upcoming["appointments"].isArray).isTrue()
        assertThat(upcoming["appointments"]).isEmpty()
        assertThat(pending["counts"].map { it.asLong() }).containsExactly(0L, 0L, 0L)
        assertThat(pending["requests"].isArray).isTrue()
        assertThat(pending["requests"]).isEmpty()
        assertThat(met["metCount"].asLong()).isZero()
        assertThat(met["totalCount"].asLong()).isZero()
        assertThat(met["appointments"].isArray).isTrue()
        assertThat(met["appointments"]).isEmpty()
        assertThat(unmatched["totalCount"].asLong()).isZero()
        assertThat(unmatched["requests"].isArray).isTrue()
        assertThat(unmatched["requests"]).isEmpty()
        listOf(upcoming, pending, met, unmatched).forEach {
            assertThat(it["hasNext"].asBoolean()).isFalse()
            assertThat(it["nextCursor"].isNull).isTrue()
        }
    }

    @Test
    fun `로그인한 회원의 신청만 나오고 다른 회원의 커서를 보내도 남의 신청은 읽히지 않는다`() {
        repeat(3) { pending(OTHER, THIRD, NOW.minusSeconds(100L + it)) }
        confirmed(OTHER, THIRD, NOW.plus(Duration.ofDays(1)))
        confirmed(OTHER, THIRD, NOW.minus(Duration.ofDays(1)))
        closed(CoffeeChatRequestStatus.REJECTED, OTHER, THIRD, NOW.minusSeconds(60))
        val othersCursor = data(authenticated(get("$PENDING?size=1"), OTHER))["nextCursor"].asText()

        assertThat(data(authenticated(get(UPCOMING), ME))["appointments"]).isEmpty()
        assertThat(data(authenticated(get(PENDING), ME))["counts"]["all"].asLong()).isZero()
        assertThat(data(authenticated(get(PENDING).param("cursor", othersCursor), ME))["requests"]).isEmpty()
        assertThat(data(authenticated(get(MET), ME))["metCount"].asLong()).isZero()
        assertThat(data(authenticated(get(UNMATCHED), ME))["totalCount"].asLong()).isZero()
    }

    @Test
    fun `OpenAPI 스펙에 내 커피챗 목록의 파라미터와 응답과 오류 스키마가 드러난다`() {
        val docs = mapper.readTree(mvc.perform(get("/v3/api-docs")).andReturn().response.contentAsByteArray)
        val schemas = docs["components"]["schemas"]
        val operations = PATHS.associateWith { docs["paths"][it]["get"] }

        operations.forEach { (path, operation) ->
            assertThat(docs["paths"][path].fieldNames().asSequence().toList()).describedAs(path).containsExactly("get")
            assertThat(operation["tags"].map { it.asText() }).describedAs(path).containsExactly("Coffee Chat My Request Query")
            listOf("401", "403").forEach { status ->
                assertThat(ref(operation, status)).describedAs("$path $status").isEqualTo("#/components/schemas/CustomResponseVoid")
            }
        }
        // 로그인한 회원 ID 는 파라미터로 드러나지 않는다. 500 은 공통 예외 처리기에서 모든 경로에 붙는다.
        val upcoming = operations.getValue(UPCOMING)
        assertThat(ref(upcoming, "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatUpcomingAppointmentsResponse")
        mapOf(
            UPCOMING to listOf("cursor", "size"),
            PENDING to listOf("direction", "cursor", "size"),
            MET to listOf("month", "cursor", "size"),
            UNMATCHED to listOf("cursor", "size"),
        ).forEach { (path, names) ->
            val operation = operations.getValue(path)
            assertThat(responseCodes(operation)).describedAs(path).containsExactlyInAnyOrder("200", "400", "401", "403", "500")
            assertThat(ref(operation, "400")).describedAs(path).isEqualTo("#/components/schemas/CustomResponseVoid")
            val parameters = operation["parameters"].associateBy { it["name"].asText() }
            assertThat(parameters.keys.toList()).describedAs(path).containsExactlyInAnyOrder(*names.toTypedArray())
            parameters.values.forEach {
                assertThat(it["in"].asText()).isEqualTo("query")
                assertThat(it["required"].asBoolean()).describedAs("$path ${it["name"]}").isFalse()
                assertThat(it["description"].asText()).describedAs("$path ${it["name"]}").isNotBlank()
            }
            assertThat(parameters.getValue("size")["schema"]["type"].asText()).isEqualTo("integer")
            assertThat(parameters.getValue("size")["schema"]["default"].asInt()).isEqualTo(20)
            assertThat(parameters.getValue("cursor")["schema"]["type"].asText()).isEqualTo("string")
        }
        val direction = operations.getValue(PENDING)["parameters"].single { it["name"].asText() == "direction" }["schema"]
        assertThat(direction["enum"].map { it.asText() }).containsExactly("ALL", "RECEIVED", "SENT")
        assertThat(direction["default"].asText()).isEqualTo("ALL")
        assertThat(operations.getValue(MET)["parameters"].single { it["name"].asText() == "month" }["schema"]["type"].asText())
            .isEqualTo("string")
        assertThat(ref(operations.getValue(PENDING), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatPendingRequestsResponse")
        assertThat(ref(operations.getValue(MET), "200")).isEqualTo("#/components/schemas/CustomResponseCoffeeChatPastAppointmentsResponse")
        assertThat(ref(operations.getValue(UNMATCHED), "200"))
            .isEqualTo("#/components/schemas/CustomResponseCoffeeChatUnmatchedRequestsResponse")

        // 응답 본문
        assertThat(properties(schemas, "CoffeeChatUpcomingAppointmentsResponse"))
            .containsExactlyInAnyOrder("totalCount", "appointments", "hasNext", "nextCursor")
        assertThat(schemas["CoffeeChatUpcomingAppointmentsResponse"]["properties"]["nextCursor"]["nullable"].asBoolean()).isTrue()
        val upcomingItem = schemas["CoffeeChatUpcomingAppointmentResponse"]["properties"]
        assertThat(upcomingItem.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*UPCOMING_FIELDS.toTypedArray())
        assertThat(upcomingItem["confirmedStartAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(upcomingItem["direction"]["enum"].map { it.asText() }).containsExactly("SENT", "RECEIVED")
        assertThat(upcomingItem["counterpart"]["\$ref"].asText()).endsWith("/CoffeeChatRequestMemberResponse")
        assertThat(upcomingItem["place"]["\$ref"].asText()).endsWith("/CoffeeChatRequestPlaceResponse")
        assertThat(upcomingItem["openChatUrl"]["type"].asText()).isEqualTo("string")

        assertThat(properties(schemas, "CoffeeChatPendingRequestsResponse"))
            .containsExactlyInAnyOrder("counts", "requests", "hasNext", "nextCursor")
        assertThat(schemas["CoffeeChatPendingRequestsResponse"]["properties"]["nextCursor"]["nullable"].asBoolean()).isTrue()
        assertThat(properties(schemas, "CoffeeChatPendingRequestCountsResponse")).containsExactlyInAnyOrder("all", "received", "sent")
        val pendingItem = schemas["CoffeeChatPendingRequestResponse"]["properties"]
        assertThat(pendingItem.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*PENDING_FIELDS.toTypedArray())
        assertThat(pendingItem["currentRound"]["\$ref"].asText()).endsWith("/CoffeeChatRequestRoundResponse")
        assertThat(pendingItem["currentResponder"]["type"].asText()).isEqualTo("boolean")
        assertThat(pendingItem["viewedByReceiver"]["type"].asText()).isEqualTo("boolean")
        assertThat(pendingItem["availableActions"]["items"]["enum"].map { it.asText() })
            .containsExactly("ACCEPT", "REJECT", "WITHDRAW", "NUDGE")
        // 신청 상세와 같은 값 목록이다.
        assertThat(pendingItem["availableActions"]["items"]["enum"])
            .isEqualTo(schemas["CoffeeChatRequestDetailResponse"]["properties"]["availableActions"]["items"]["enum"])
        // 콕 찌르기가 언제 있는지(보낸 신청, 48시간, 한 번)를 항목 설명과 목록 설명에 적는다.
        assertThat(pendingItem["availableActions"]["description"].asText()).contains("NUDGE", "내가 보낸 신청", "48시간", "찌르고 나면 빠진다")
        assertThat(operations.getValue(PENDING)["description"].asText())
            .contains("NUDGE", "48시간", "POST /v1/coffee-chats/requests/{requestId}/nudge")
        // 가능한 행동은 표시용 값이고 수락 때 자격과 일정 충돌을 다시 검사한다는 점을 신청 상세와 같은 문장으로 알린다.
        val detailActions =
            CoffeeChatRequestDetailResponse::class.java
                .getDeclaredField("availableActions")
                .getAnnotation(io.swagger.v3.oas.annotations.media.Schema::class.java)
                .description
        listOf("화면 표시용 값", "COFFEE_CHAT_REQUEST-409-11·409-12, MEMBER-404-04").forEach { sentence ->
            assertThat(detailActions).contains(sentence)
            assertThat(pendingItem["availableActions"]["description"].asText()).contains(sentence)
        }
        // 탈퇴한 상대의 기록은 남지만 영구 삭제된 상대와의 신청은 지워진다는 점을 기록이 남는 두 목록에 적는다.
        listOf(UPCOMING, MET).forEach { path ->
            assertThat(operations.getValue(path)["description"].asText()).describedAs(path).contains("탈퇴", "영구 삭제")
        }

        assertThat(properties(schemas, "CoffeeChatPastAppointmentsResponse"))
            .containsExactlyInAnyOrder("metCount", "totalCount", "appointments", "hasNext", "nextCursor")
        assertThat(properties(schemas, "CoffeeChatPastAppointmentResponse")).containsExactlyInAnyOrder(*MET_FIELDS.toTypedArray())

        assertThat(properties(schemas, "CoffeeChatUnmatchedRequestsResponse"))
            .containsExactlyInAnyOrder("totalCount", "requests", "hasNext", "nextCursor")
        val unmatchedItem = schemas["CoffeeChatUnmatchedRequestResponse"]["properties"]
        assertThat(unmatchedItem.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*UNMATCHED_FIELDS.toTypedArray())
        assertThat(unmatchedItem["status"]["enum"].map { it.asText() })
            .containsExactly("PENDING", "CONFIRMED", "REJECTED", "EXPIRED", "WITHDRAWN")
        assertThat(unmatchedItem["closedAt"]["format"].asText()).isEqualTo("date-time")
        assertThat(unmatchedItem["reapplyAvailableAt"]["nullable"].asBoolean()).isTrue()

        // 오픈채팅 링크는 예정된 약속에만 있고, 거절 사유·이야기·후기 값은 어떤 목록 스키마에도 없다.
        val listSchemas =
            listOf(
                "CoffeeChatUpcomingAppointmentsResponse",
                "CoffeeChatUpcomingAppointmentResponse",
                "CoffeeChatPendingRequestsResponse",
                "CoffeeChatPendingRequestCountsResponse",
                "CoffeeChatPendingRequestResponse",
                "CoffeeChatPastAppointmentsResponse",
                "CoffeeChatPastAppointmentResponse",
                "CoffeeChatUnmatchedRequestsResponse",
                "CoffeeChatUnmatchedRequestResponse",
                "CoffeeChatRequestMemberResponse",
            )
        listSchemas.forEach { name ->
            assertThat(properties(schemas, name))
                .describedAs(name)
                .doesNotContain("rejectReason", "reason", "detail", "story", "review", "reviewStatus", "businessCard")
        }
        (listSchemas - "CoffeeChatUpcomingAppointmentResponse").forEach { name ->
            assertThat(properties(schemas, name)).describedAs(name).doesNotContain("openChatUrl")
        }
    }

    private fun seedEveryList() {
        confirmed(ME, OTHER, NOW.plus(Duration.ofDays(1)))
        confirmed(ME, OTHER, NOW.minus(Duration.ofDays(1)))
        pending(ME, OTHER, NOW.minusSeconds(60))
        closed(CoffeeChatRequestStatus.REJECTED, ME, OTHER, NOW.minusSeconds(60))
    }

    private fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant,
    ): Long = fixture.requests.existingRequest(requesterId, receiverId, requestedAt = requestedAt).requireId().value

    private fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
    ): Long =
        fixture.requests
            .existingRequest(
                requesterId = requesterId,
                receiverId = receiverId,
                status = CoffeeChatRequestStatus.CONFIRMED,
                requestedAt = startAt.minus(Duration.ofDays(5)),
                statusChangedAt = startAt.minus(Duration.ofDays(4)),
                confirmedStartAt = startAt,
            ).requireId()
            .value

    private fun closed(
        status: CoffeeChatRequestStatus,
        requesterId: Long,
        receiverId: Long,
        changedAt: Instant,
    ): Long =
        fixture.requests
            .existingRequest(
                requesterId = requesterId,
                receiverId = receiverId,
                status = status,
                requestedAt = changedAt.minus(Duration.ofDays(1)),
                statusChangedAt = changedAt,
            ).requireId()
            .value

    /** [viewer] 가 본 신청함의 항목과 신청 상세의 availableActions 가 모두 [expected] 다(순서 포함). */
    private fun assertActions(
        viewer: Long,
        requestId: Long,
        vararg expected: String,
    ) {
        val listed =
            data(authenticated(get(PENDING), viewer))["requests"]
                .single { it["requestId"].asLong() == requestId }["availableActions"]
                .map { it.asText() }
        val detail = data(authenticated(get("$REQUESTS/$requestId"), viewer))["availableActions"].map { it.asText() }
        assertThat(listed).describedAs("list $viewer $requestId").containsExactly(*expected)
        assertThat(detail).describedAs("detail $viewer $requestId").containsExactly(*expected)
    }

    private fun assertCounterpart(
        counterpart: JsonNode,
        memberId: Long,
        name: String,
        part: String,
    ) {
        assertThat(counterpart.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("memberId", "name", "part")
        assertThat(counterpart["memberId"].asLong()).isEqualTo(memberId)
        assertThat(counterpart["name"].asText()).isEqualTo(name)
        assertThat(counterpart["part"].asText()).isEqualTo(part)
    }

    private fun assertPlace(place: JsonNode) {
        assertThat(place.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("name", "address", "naverMapUrl")
        assertThat(place["name"].asText()).isEqualTo(PLACE_NAME)
        assertThat(place["address"].asText()).isEqualTo(PLACE_ADDRESS)
        assertThat(place["naverMapUrl"].asText()).isEqualTo(PLACE_MAP_URL)
    }

    private fun properties(
        schemas: JsonNode,
        name: String,
    ): List<String> = schemas[name]["properties"].fieldNames().asSequence().toList()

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

    private fun data(request: MockHttpServletRequestBuilder): JsonNode {
        val response = mvc.perform(request).andReturn().response
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        return mapper.readTree(response.contentAsByteArray)["data"]
    }

    private fun raw(
        path: String,
        actorMemberId: Long,
    ): String {
        val response = mvc.perform(authenticated(get(path), actorMemberId)).andReturn().response
        assertThat(response.status).describedAs(response.contentAsString).isEqualTo(200)
        return response.contentAsString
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
        // 컨트롤러가 돌려준 CustomResponse 의 상태를 HTTP 상태로 옮긴다.
        CustomResponseStatusAspect::class,
        CoffeeChatMyRequestQueryController::class,
        // 신청함의 가능한 행동을 같은 신청의 상세 응답과 견주고, 찌른 뒤의 변화를 보기 위해 올린다.
        CoffeeChatRequestQueryController::class,
        CoffeeChatRequestNudgeCommandController::class,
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

        @Bean fun fixture(): CoffeeChatMyRequestTestFixture = CoffeeChatMyRequestTestFixture()

        @Bean
        fun coffeeChatMyRequestQueryService(fixture: CoffeeChatMyRequestTestFixture): CoffeeChatMyRequestQueryService = fixture.service

        @Bean
        fun coffeeChatRequestQueryService(fixture: CoffeeChatMyRequestTestFixture): CoffeeChatRequestQueryService = fixture.requests.queryService

        @Bean
        fun coffeeChatRequestNudgeService(fixture: CoffeeChatMyRequestTestFixture): CoffeeChatRequestNudgeService = fixture.requests.nudgeService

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
        const val UPCOMING = "/v1/coffee-chats/me/requests/upcoming"
        const val PENDING = "/v1/coffee-chats/me/requests/pending"
        const val MET = "/v1/coffee-chats/me/requests/history/met"
        const val UNMATCHED = "/v1/coffee-chats/me/requests/history/unmatched"
        val PATHS = listOf(UPCOMING, PENDING, MET, UNMATCHED)
        const val REQUESTS = "/v1/coffee-chats/requests"
        const val ME = 1L
        const val OTHER = 2L
        const val THIRD = 3L
        const val REJECT_DETAIL = "이번 달은 일정이 꽉 찼어요"

        val UPCOMING_FIELDS = listOf("requestId", "confirmedStartAt", "direction", "counterpart", "place", "openChatUrl")
        val PENDING_FIELDS =
            listOf(
                "requestId",
                "direction",
                "counterpart",
                "requestedAt",
                "currentRound",
                "currentResponder",
                "availableActions",
                "viewedByReceiver",
            )
        val MET_FIELDS = listOf("requestId", "confirmedStartAt", "direction", "counterpart", "place")
        val UNMATCHED_FIELDS =
            listOf(
                "requestId",
                "status",
                "direction",
                "currentResponder",
                "counterpart",
                "requestedAt",
                "closedAt",
                "reapplyAvailableAt",
            )
    }
}
