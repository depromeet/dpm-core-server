package core.application.rollingPaper.presentation.controller

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.configuration.OperationIdCustomizer
import core.application.common.configuration.SwaggerConfig
import core.application.common.configuration.SwaggerConvertersConfig
import core.application.common.exception.GlobalExceptionHandler
import core.application.rollingPaper.application.service.RollingPaperCommandService
import core.application.rollingPaper.application.service.RollingPaperGiftService
import core.application.rollingPaper.application.service.RollingPaperInviteService
import core.application.rollingPaper.application.service.RollingPaperQueryService
import core.application.rollingPaper.application.service.RollingPaperReportService
import core.application.rollingPaper.application.service.RollingPaperSessionService
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import jakarta.servlet.Filter
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.Mockito.mock
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.springdoc.core.configuration.SpringDocConfiguration
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/**
 * 롤링페이퍼 API 계약 테스트.
 * - 작성(3경로)·초대 발급·이벤트·받는 사람 목록·조회·읽음·신고 모두 구현됨(501 없음).
 * - 작성은 받는 사람 지정 방식에 따라 주소가 셋: 목록(members/{id}, read:member) / 초대링크(invites/{slug}, 로그인) / 답장({id}/replies, 로그인).
 * - 신고(#772)는 로그인만 하면(역할 없어도) 가능(isAuthenticated). 이벤트·D1 은 비로그인, 그 외 보호 경로는 익명 접근 불가. #770 받는 사람 목록은 역할 없으면 403(유지).
 */
@SpringJUnitConfig(RollingPaperContractControllerTest.Config::class)
@WebAppConfiguration
@TestPropertySource(
    properties = [
        "springdoc.default-produces-media-type=application/json",
        "springdoc.api-docs.version=openapi_3_0",
    ],
)
class RollingPaperContractControllerTest {
    @Autowired lateinit var context: WebApplicationContext

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var commandService: RollingPaperCommandService

    @Autowired lateinit var inviteService: RollingPaperInviteService

    @Autowired lateinit var reportService: RollingPaperReportService

    @Autowired lateinit var queryService: RollingPaperQueryService

    @Autowired lateinit var giftService: RollingPaperGiftService

    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        reset(commandService, inviteService, reportService, queryService, giftService)
        Mockito.`when`(inviteService.createMyInvite(RollingPaperPrincipal.Member(MemberId(1)))).thenReturn("a1b2c3d4e5f6g7h8")
        mvc =
            MockMvcBuilders.webAppContextSetup(context)
                .addFilters<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(
                    context.getBean("springSecurityFilterChain", Filter::class.java),
                )
                .build()
    }

    @Test
    fun `신고는 로그인만 하면(역할 없어도) 2xx 이며 report 를 호출한다`() {
        mvc.perform(authenticated(reportEndpoint())).andExpect(status().is2xxSuccessful)
        verify(reportService).report(RollingPaperPrincipal.Member(MemberId(1)), 1, RollingPaperReportReason.SPAM, null)
    }

    @Test
    fun `목록 경로 작성은 read_member 로 2xx 이며 writeToMember 를 호출한다`() {
        mvc.perform(authenticated(writeMemberEndpoint(), "read:member")).andExpect(status().is2xxSuccessful)
        verify(commandService).writeToMember(
            MemberId(1),
            MemberId(2),
            RollingPaperStationery.HOLLY,
            RollingPaperVisibility.PUBLIC,
            "메리 크리스마스",
            "11111111-1111-1111-1111-111111111111",
        )
    }

    @Test
    fun `목록 경로 작성은 requestKey 가 UUID 형식이 아니면 저장 전에 400 이다`() {
        mvc.perform(authenticated(json(post("/v1/members/2/rolling-papers"), INVALID_KEY_BODY), "read:member"))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `초대링크·답장·초대발급은 로그인만 하면(역할 없어도) 2xx 다`() {
        mvc.perform(authenticated(writeInviteEndpoint())).andExpect(status().is2xxSuccessful)
        mvc.perform(authenticated(writeReplyEndpoint())).andExpect(status().is2xxSuccessful)
        mvc.perform(authenticated(createInviteEndpoint())).andExpect(status().is2xxSuccessful)
        verify(commandService).writeViaInvite(
            RollingPaperPrincipal.Member(MemberId(1)),
            "a1b2c3d4e5f6g7h8",
            RollingPaperStationery.HOLLY,
            RollingPaperVisibility.PUBLIC,
            "메리 크리스마스",
            "11111111-1111-1111-1111-111111111111",
        )
    }

    @Test
    fun `내 요약·받은·보낸·읽음은 로그인만 하면(역할 없어도) 2xx 다`() {
        mvc.perform(authenticated(myEndpoint())).andExpect(status().is2xxSuccessful)
        mvc.perform(authenticated(myReceivedEndpoint())).andExpect(status().is2xxSuccessful)
        mvc.perform(authenticated(mySentEndpoint())).andExpect(status().is2xxSuccessful)
        mvc.perform(authenticated(markReadEndpoint())).andExpect(status().is2xxSuccessful)
    }

    @Test
    fun `친구 페이지·초대장 경로 권한(04 read_member·D3 로그인·D1 비로그인)`() {
        mvc.perform(authenticated(memberPageEndpoint(), "read:member")).andExpect(status().is2xxSuccessful) // 04
        mvc.perform(authenticated(invitePageEndpoint())).andExpect(status().is2xxSuccessful) // D3(역할 없어도 로그인이면)
        mvc.perform(invitePreviewEndpoint()).andExpect(status().is2xxSuccessful) // D1(비로그인)
    }

    @Test
    fun `초대장 미리보기는 로그인 상태면 요청자 principal 을 넘기며 2xx 다`() {
        mvc.perform(authenticated(invitePreviewEndpoint(), actorMemberId = 7)).andExpect(status().is2xxSuccessful)
        verify(queryService).getInvitePreview("a1b2c3d4e5f6g7h8", RollingPaperPrincipal.Member(MemberId(7)))
    }

    @Test
    fun `이벤트 조회 API는 비로그인으로도 2xx 다`() {
        mvc.perform(eventEndpoint()).andExpect(status().is2xxSuccessful)
    }

    @Test
    fun `받는 사람 목록 API는 read_member 로 501 이 아니라 2xx 다`() {
        mvc.perform(authenticated(recipientsEndpoint(), "read:member")).andExpect(status().is2xxSuccessful)
    }

    @Test
    fun `현재 기수 역할이 없으면 read_member 경로(목록 작성·받는 사람 목록·04)는 403 이다`() {
        readMemberEndpoints().forEach { request ->
            mvc.perform(authenticated(request)).andExpect(status().isForbidden)
        }
    }

    @Test
    fun `익명은 보호 경로(이벤트 제외)에 접근할 수 없다`() {
        guardedEndpoints().forEach { request ->
            val httpStatus = mvc.perform(request).andReturn().response.status
            assertTrue(httpStatus in listOf(401, 403), "익명 접근이 막히지 않음: $httpStatus")
        }
    }

    @Test
    fun `OpenAPI에 작성 3경로·초대 발급·이벤트·받는 사람 목록·신고 경로는 501 없이 선언한다`() {
        val document =
            mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        // 신고(#772): 더 이상 스텁 아님 → 501 없이 200
        val report = document.path("paths").path("/v1/rolling-papers/{rollingPaperId}/reports").path("post")
        assertTrue(!report.isMissingNode, "신고 경로 없음")
        assertFalse(report.path("responses").has("501"), "신고 경로에 501 이 남아있다")
        assertTrue(report.path("responses").has("204"), "신고 경로에 204 이 없다")
        val writePaths =
            listOf(
                "/v1/members/{memberId}/rolling-papers",
                "/v1/rolling-papers/invites/{slug}/rolling-papers",
                "/v1/rolling-papers/{rollingPaperId}/replies",
                "/v1/rolling-papers/me/invite",
            )
        writePaths.forEach { path ->
            val write = document.path("paths").path(path).path("post")
            assertTrue(!write.isMissingNode, "작성/초대 경로 없음: $path")
            assertFalse(write.path("responses").has("501"), "작성/초대 경로에 501 이 남아있다: $path")
            assertTrue(write.path("responses").has("201"), "작성/초대 경로에 201 이 없다: $path")
        }

        val event = document.path("paths").path("/v1/rolling-papers/event").path("get")
        assertTrue(!event.isMissingNode, "이벤트 경로 없음")
        assertFalse(event.path("responses").has("501"), "이벤트 경로에 501 이 남아있다")
        assertTrue(event.path("responses").has("200"), "이벤트 경로에 200 이 없다")

        val recipients = document.path("paths").path("/v1/rolling-papers/recipients").path("get")
        assertTrue(!recipients.isMissingNode, "받는 사람 목록 경로 없음")
        assertFalse(recipients.path("responses").has("501"), "받는 사람 목록 경로에 501 이 남아있다")
        assertTrue(recipients.path("responses").has("200"), "받는 사람 목록 경로에 200 이 없다")

        // #768·#769 신규 구현 조회 경로: 501 없이 200
        listOf(
            "/v1/rolling-papers/me",
            "/v1/rolling-papers/me/received",
            "/v1/rolling-papers/me/sent",
            "/v1/members/{memberId}/rolling-papers",
            "/v1/rolling-papers/invites/{slug}/rolling-papers",
            "/v1/rolling-papers/invites/{slug}",
        ).forEach { path ->
            val op = document.path("paths").path(path).path("get")
            assertTrue(!op.isMissingNode, "조회 경로 없음: $path")
            assertFalse(op.path("responses").has("501"), "조회 경로에 501 이 남아있다: $path")
            assertTrue(op.path("responses").has("200"), "조회 경로에 200 이 없다: $path")
        }
        // 한 장 읽음 PATCH: 501 없음
        val read = document.path("paths").path("/v1/rolling-papers/{rollingPaperId}/read").path("patch")
        assertTrue(!read.isMissingNode, "읽음 경로 없음")
        assertFalse(read.path("responses").has("501"), "읽음 경로에 501 이 남아있다")
    }

    @Test
    fun `OpenAPI에 롤페와 함께 초대장(gift) 4경로와 v2 조회 2경로가 응답 코드·필드와 함께 선언된다`() {
        val document =
            mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.contentAsString)
        val paths = document.path("paths")

        // 만들기: POST, 201·400·401·409
        val create = paths.path("/v1/rolling-papers/gifts").path("post")
        assertTrue(!create.isMissingNode, "gift 만들기 경로 없음")
        listOf("201", "400", "401", "409").forEach { assertTrue(create.path("responses").has(it), "gift 만들기에 $it 없음") }

        // 확정: PATCH, 204·401·404
        val confirm = paths.path("/v1/rolling-papers/gifts/{token}/confirm").path("patch")
        assertTrue(!confirm.isMissingNode, "gift 확정 경로 없음")
        listOf("204", "401", "404").forEach { assertTrue(confirm.path("responses").has(it), "gift 확정에 $it 없음") }

        // 미리보기: GET, 200·404
        val preview = paths.path("/v1/rolling-papers/gifts/{token}").path("get")
        assertTrue(!preview.isMissingNode, "gift 미리보기 경로 없음")
        listOf("200", "404").forEach { assertTrue(preview.path("responses").has(it), "gift 미리보기에 $it 없음") }

        // 받기: POST, 201·400·401·403·404·409
        val claim = paths.path("/v1/rolling-papers/gifts/{token}/claim").path("post")
        assertTrue(!claim.isMissingNode, "gift 받기 경로 없음")
        listOf("201", "400", "401", "403", "404", "409").forEach { assertTrue(claim.path("responses").has(it), "gift 받기에 $it 없음") }

        // v2 조회 2경로
        listOf("/v2/rolling-papers/me/sent", "/v2/rolling-papers/me/received").forEach { path ->
            val op = paths.path(path).path("get")
            assertTrue(!op.isMissingNode, "v2 조회 경로 없음: $path")
            assertTrue(op.path("responses").has("200"), "v2 조회에 200 없음: $path")
        }

        // 응답 DTO 필드 존재(components.schemas)
        val schemas = document.path("components").path("schemas")
        assertTrue(schemas.path("RollingPaperGiftResponse").path("properties").has("token"), "gift 응답에 token 필드 없음")
        assertTrue(schemas.path("RollingPaperGiftResponse").path("properties").has("giftId"), "gift 응답에 giftId 필드 없음")
        assertTrue(schemas.path("RollingPaperGiftPreviewResponse").path("properties").has("state"), "미리보기 응답에 state 필드 없음")
        assertTrue(
            schemas.path("MySentRollingPapersV2Response").path("properties").has("pendingRollingPapers"),
            "v2 보낸 응답에 pendingRollingPapers 필드 없음",
        )
        assertTrue(
            schemas.path("PendingRollingPaperItem").path("properties").has("token"),
            "대기 중 항목에 token('링크 다시 공유하기'용) 없음",
        )
        assertTrue(schemas.path("PendingRollingPaperItem").path("properties").has("recipientName"), "대기 중 항목에 recipientName 없음")
        assertTrue(schemas.path("PendingRollingPaperItem").path("properties").has("createdAt"), "대기 중 항목에 createdAt(정렬 기준) 없음")
        val receivedItem = schemas.path("MyReceivedRollingPaperV2Item").path("properties")
        assertTrue(receivedItem.has("fromGift"), "v2 받은 항목에 fromGift 필드 없음")
        assertTrue(receivedItem.has("hasReplied"), "v2 받은 항목에 hasReplied 필드 없음")
    }

    private fun reportEndpoint(): MockHttpServletRequestBuilder = json(post("/v1/rolling-papers/1/reports"), REPORT_BODY)

    private fun memberPageEndpoint(): MockHttpServletRequestBuilder = get("/v1/members/2/rolling-papers")

    private fun invitePageEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/invites/a1b2c3d4e5f6g7h8/rolling-papers")

    private fun invitePreviewEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/invites/a1b2c3d4e5f6g7h8")

    private fun myEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/me")

    private fun myReceivedEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/me/received")

    private fun mySentEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/me/sent")

    private fun markReadEndpoint(): MockHttpServletRequestBuilder = patch("/v1/rolling-papers/1/read")

    private fun writeMemberEndpoint(): MockHttpServletRequestBuilder = json(post("/v1/members/2/rolling-papers"), WRITE_BODY)

    private fun writeInviteEndpoint(): MockHttpServletRequestBuilder = json(post("/v1/rolling-papers/invites/a1b2c3d4e5f6g7h8/rolling-papers"), WRITE_BODY)

    private fun writeReplyEndpoint(): MockHttpServletRequestBuilder = json(post("/v1/rolling-papers/1/replies"), WRITE_BODY)

    private fun createInviteEndpoint(): MockHttpServletRequestBuilder = post("/v1/rolling-papers/me/invite")

    private fun eventEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/event")

    private fun recipientsEndpoint(): MockHttpServletRequestBuilder = get("/v1/rolling-papers/recipients")

    private fun createGiftEndpoint(): MockHttpServletRequestBuilder = json(post("/v1/rolling-papers/gifts"), GIFT_CREATE_BODY)

    private fun confirmGiftEndpoint(): MockHttpServletRequestBuilder = patch("/v1/rolling-papers/gifts/mockgift00000001/confirm")

    private fun claimGiftEndpoint(): MockHttpServletRequestBuilder = post("/v1/rolling-papers/gifts/mockgift00000001/claim")

    private fun mySentV2Endpoint(): MockHttpServletRequestBuilder = get("/v2/rolling-papers/me/sent")

    private fun myReceivedV2Endpoint(): MockHttpServletRequestBuilder = get("/v2/rolling-papers/me/received")

    /** read:member 가 필요한 경로(역할 없으면 403). #770 받는 사람 목록 포함. 신고는 isAuthenticated 라 여기 없음. */
    private fun readMemberEndpoints(): List<MockHttpServletRequestBuilder> = listOf(writeMemberEndpoint(), recipientsEndpoint(), memberPageEndpoint())

    /** 익명 접근이 막혀야 하는 보호 경로(permitAll 인 이벤트·D1 제외). */
    private fun guardedEndpoints(): List<MockHttpServletRequestBuilder> =
        readMemberEndpoints() + writeInviteEndpoint() + writeReplyEndpoint() + createInviteEndpoint() +
            myEndpoint() + myReceivedEndpoint() + mySentEndpoint() + markReadEndpoint() + invitePageEndpoint() + reportEndpoint() +
            createGiftEndpoint() + confirmGiftEndpoint() + claimGiftEndpoint() + mySentV2Endpoint() + myReceivedV2Endpoint()

    private fun json(
        request: MockHttpServletRequestBuilder,
        body: String,
    ): MockHttpServletRequestBuilder = request.contentType(MediaType.APPLICATION_JSON).content(body)

    private fun authenticated(
        request: MockHttpServletRequestBuilder,
        vararg authorities: String,
        actorMemberId: Long = 1,
    ): MockHttpServletRequestBuilder =
        request.requestAttr(
            RequestAttributeSecurityContextRepository.DEFAULT_REQUEST_ATTR_NAME,
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken(actorMemberId.toString(), null, authorities.map(::SimpleGrantedAuthority)),
            ),
        )

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity(proxyTargetClass = true)
    @Import(
        RollingPaperQueryController::class,
        RollingPaperCommandController::class,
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
        @Bean
        fun rollingPaperCommandService(): RollingPaperCommandService = mock(RollingPaperCommandService::class.java)

        @Bean
        fun rollingPaperInviteService(): RollingPaperInviteService = mock(RollingPaperInviteService::class.java)

        @Bean
        fun rollingPaperReportService(): RollingPaperReportService = mock(RollingPaperReportService::class.java)

        @Bean
        fun rollingPaperSessionService(): RollingPaperSessionService = mock(RollingPaperSessionService::class.java)

        @Bean
        fun rollingPaperQueryService(): RollingPaperQueryService = mock(RollingPaperQueryService::class.java)

        @Bean
        fun rollingPaperGiftService(): RollingPaperGiftService = mock(RollingPaperGiftService::class.java)

        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(CurrentMemberIdArgumentResolver())
            // 롤페 /me 는 @CurrentRollingPaperPrincipal 로 바뀌었으므로 리졸버를 추가해야 2xx 가 나온다.
            resolvers.add(core.application.rollingPaper.presentation.resolver.CurrentRollingPaperPrincipalArgumentResolver())
            resolvers.add(
                core.application.rollingPaper.presentation.resolver.CurrentRollingPaperPrincipalOrNullArgumentResolver(
                    core.application.rollingPaper.presentation.resolver.CurrentRollingPaperPrincipalArgumentResolver(),
                ),
            )
        }

        @Bean
        fun security(http: HttpSecurity): SecurityFilterChain =
            http.csrf { it.disable() }
                .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private companion object {
        const val WRITE_BODY =
            """{"stationery":"HOLLY","content":"메리 크리스마스","visibility":"PUBLIC","requestKey":"11111111-1111-1111-1111-111111111111"}"""
        const val INVALID_KEY_BODY =
            """{"stationery":"HOLLY","content":"메리 크리스마스","visibility":"PUBLIC","requestKey":"not-a-uuid"}"""
        const val REPORT_BODY = """{"reason":"SPAM","detail":null}"""
        const val GIFT_CREATE_BODY =
            """{"recipientName":"홍길동","stationery":"HOLLY","content":"메리 크리스마스","visibility":"PUBLIC","requestKey":"11111111-1111-1111-1111-111111111111"}"""
    }
}
