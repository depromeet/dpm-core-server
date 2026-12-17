package core.application.security.oauth.token

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.common.logging.MdcLoggingFilter
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.outbound.MemberPersistencePort
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.MDC
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class JwtAuthenticationFilterTest {
    private val jwtTokenProvider = mock(JwtTokenProvider::class.java)
    private val members = mock(MemberPersistencePort::class.java)
    private val identities = mock(LoginIdentityValidator::class.java)
    private val externalMembers = mock(ExternalMemberPersistencePort::class.java)
    private val filter = JwtAuthenticationFilter(jwtTokenProvider, JwtTokenResolver(), ObjectMapper(), members, identities, mock(MergedMemberResolver::class.java), externalMembers)

    @AfterEach
    fun tearDown() {
        SecurityContextHolder.clearContext()
        MDC.clear()
    }

    @Test
    fun `유효하지 않은 토큰 쿠키는 무시하고 비로그인으로 진행한다`() {
        `when`(jwtTokenProvider.validateToken(anyString())).thenReturn(false)
        val request = request().apply { setCookies(Cookie("accessToken", "other-env-token"), Cookie("refreshToken", "expired")) }
        val chain = MockFilterChain()

        filter.doFilter(request, MockHttpServletResponse(), chain)

        assertThat(chain.request).isNotNull()
        assertThat(SecurityContextHolder.getContext().authentication).isNull()
    }

    @Test
    fun `유효하지 않은 Bearer 토큰은 401로 응답한다`() {
        `when`(jwtTokenProvider.validateToken(anyString())).thenReturn(false)
        val request = request().apply { addHeader("Authorization", "Bearer invalid") }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        assertThat(chain.request).isNull()
        assertThat(response.status).isEqualTo(401)
        assertThat(response.contentAsString).contains("JWT-401-1")
        assertThat(response.getHeader(MdcLoggingFilter.LOG_SUBJECT_HEADER)).isNull()
    }

    @Test
    fun `Bearer 형식이 아닌 Authorization 헤더는 401로 응답한다`() {
        val request = request().apply { addHeader("Authorization", "Basic abc") }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        assertThat(chain.request).isNull()
        assertThat(response.status).isEqualTo(401)
        assertThat(response.contentAsString).contains("JWT-401-4")
    }

    @Test
    fun `유효한 토큰 쿠키는 인증한다`() {
        val authentication = UsernamePasswordAuthenticationToken("1", "valid", emptyList())
        `when`(jwtTokenProvider.validateToken("valid")).thenReturn(true)
        `when`(jwtTokenProvider.getAuthentication("valid")).thenReturn(authentication)
        `when`(jwtTokenProvider.getMemberId("valid")).thenReturn(1L)
        `when`(members.isLoginAvailable(1L)).thenReturn(true)
        `when`(members.findById(core.domain.member.vo.MemberId(1L))).thenReturn(null)
        val identity = core.domain.member.vo.LoginIdentity(core.domain.member.enums.LoginMethod.KAKAO, 10)
        `when`(jwtTokenProvider.getSessionIdentity("valid")).thenReturn(identity)
        `when`(identities.isValid(1L, identity)).thenReturn(true)
        val request = request().apply { setCookies(Cookie("accessToken", "valid")) }
        val chain = MockFilterChain()

        filter.doFilter(request, MockHttpServletResponse(), chain)

        assertThat(chain.request).isNotNull()
        assertThat(SecurityContextHolder.getContext().authentication).isEqualTo(authentication)
    }

    @Test
    fun `Swagger 경로는 잘못된 Bearer 토큰이 있어도 토큰을 검사하지 않는다`() {
        val request = MockHttpServletRequest("GET", "/swagger-ui/index.html").apply { addHeader("Authorization", "Bearer invalid") }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        assertThat(chain.request).isNotNull()
        assertThat(response.status).isEqualTo(200)
    }

    @Test
    fun `삭제 회원의 유효한 access refresh Bearer 쿠키는 기존 인증도 지우고 401로 차단한다`() {
        `when`(jwtTokenProvider.validateToken("valid")).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId("valid")).thenReturn(1L)
        `when`(members.isLoginAvailable(1L)).thenReturn(false)
        listOf(
            request().apply { addHeader("Authorization", "Bearer valid") },
            request().apply { setCookies(Cookie("accessToken", "valid")) },
            request().apply { setCookies(Cookie("refreshToken", "valid")) },
        ).forEach { request ->
            SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken("1", "valid", emptyList())
            val response = MockHttpServletResponse()
            val chain = MockFilterChain()
            filter.doFilter(request, response, chain)
            assertThat(response.status).isEqualTo(401)
            assertThat(response.contentAsString).contains("JWT-401-1")
            assertThat(chain.request).isNull()
            assertThat(SecurityContextHolder.getContext().authentication).isNull()
        }
    }

    @Test
    fun `유효한 서명이어도 해제된 로그인 수단은 access와 refresh 모두 거절한다`() {
        `when`(jwtTokenProvider.validateToken("unlinked")).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId("unlinked")).thenReturn(1L)
        `when`(members.isLoginAvailable(1L)).thenReturn(true)
        listOf("accessToken", "refreshToken").forEach { cookie ->
            val response = MockHttpServletResponse()
            val chain = MockFilterChain()
            filter.doFilter(request().apply { setCookies(Cookie(cookie, "unlinked")) }, response, chain)
            assertThat(response.status).isEqualTo(401)
            assertThat(chain.request).isNull()
        }
    }

    @Test
    fun `해제되거나 이전 형식인 쿠키가 남아도 공개 로그인은 익명으로 진행한다`() {
        `when`(jwtTokenProvider.validateToken("stale")).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId("stale")).thenReturn(1L)
        `when`(members.isLoginAvailable(1)).thenReturn(true)
        listOf("/login/email", "/login/auth/apple", "/v1/members/login/auth/apple", "/login/kakao").forEach { path ->
            val chain = MockFilterChain()
            filter.doFilter(MockHttpServletRequest("POST", path).apply { setCookies(Cookie("accessToken", "stale")) }, MockHttpServletResponse(), chain)
            assertThat(chain.request).isNotNull()
            assertThat(SecurityContextHolder.getContext().authentication).isNull()
        }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        filter.doFilter(MockHttpServletRequest("POST", "/login/email").apply { addHeader("Authorization", "Bearer stale") }, response, chain)
        assertThat(response.status).isEqualTo(401)
        assertThat(chain.request).isNull()
    }

    @Test
    fun `해제된 access 쿠키 다음의 유효한 refresh 계정은 인증할 수 있다`() {
        `when`(jwtTokenProvider.validateToken(anyString())).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId("stale")).thenReturn(1L)
        `when`(jwtTokenProvider.getMemberId("valid")).thenReturn(1L)
        `when`(members.isLoginAvailable(1)).thenReturn(true)
        val identity = core.domain.member.vo.LoginIdentity(core.domain.member.enums.LoginMethod.APPLE, 11)
        `when`(jwtTokenProvider.getSessionIdentity("valid")).thenReturn(identity)
        `when`(identities.isValid(1, identity)).thenReturn(true)
        val authentication = UsernamePasswordAuthenticationToken("1", "valid", emptyList())
        `when`(jwtTokenProvider.getAuthentication("valid")).thenReturn(authentication)
        `when`(members.findById(core.domain.member.vo.MemberId(1L))).thenReturn(null)
        val chain = MockFilterChain()
        filter.doFilter(request().apply { setCookies(Cookie("accessToken", "stale"), Cookie("refreshToken", "valid")) }, MockHttpServletResponse(), chain)
        assertThat(chain.request).isNotNull()
        assertThat(SecurityContextHolder.getContext().authentication).isEqualTo(authentication)
    }

    @Test
    fun `merged bearer authenticates as retained member without cookie or client retry`() {
        val resolver = mock(MergedMemberResolver::class.java)
        val filter = JwtAuthenticationFilter(jwtTokenProvider, JwtTokenResolver(), ObjectMapper(), members, identities, resolver, externalMembers)
        `when`(jwtTokenProvider.validateToken("merged")).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId("merged")).thenReturn(1L)
        `when`(resolver.resolve("merged")).thenReturn(MergedMemberResolver.ResolvedMember(2, listOf(1, 2)))
        val authentication = UsernamePasswordAuthenticationToken("2", "merged", emptyList())
        `when`(jwtTokenProvider.getAuthentication("merged", 2)).thenReturn(authentication)
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        filter.doFilter(request().apply { addHeader("Authorization", "Bearer merged") }, response, chain)
        assertThat(response.status).isEqualTo(200)
        assertThat(chain.request).isNotNull()
        assertThat(SecurityContextHolder.getContext().authentication.name).isEqualTo("2")
        assertThat(response.getHeader(MdcLoggingFilter.LOG_SUBJECT_HEADER)).isEqualTo("m:2")
    }

    @Test
    fun `id 가 같은 회원과 외부인을 로그 헤더와 MDC 에서 구분한다`() {
        val identity = core.domain.member.vo.LoginIdentity(core.domain.member.enums.LoginMethod.KAKAO, 10)
        `when`(jwtTokenProvider.validateToken(anyString())).thenReturn(true)
        `when`(jwtTokenProvider.getMemberId(anyString())).thenReturn(12L)
        `when`(jwtTokenProvider.getSubjectType("member")).thenReturn(SubjectType.MEMBER)
        `when`(jwtTokenProvider.getSubjectType("external")).thenReturn(SubjectType.EXTERNAL_MEMBER)
        `when`(members.isLoginAvailable(12L)).thenReturn(true)
        `when`(jwtTokenProvider.getSessionIdentity("member")).thenReturn(identity)
        `when`(identities.isValid(12L, identity)).thenReturn(true)
        `when`(externalMembers.findById(ExternalMemberId(12L)))
            .thenReturn(ExternalMember(ExternalMemberId(12L), OAuthProvider.KAKAO, "external-id", "외부인"))
        val authentication = UsernamePasswordAuthenticationToken("12", "token", emptyList())
        `when`(jwtTokenProvider.getAuthentication("member")).thenReturn(authentication)
        `when`(jwtTokenProvider.getExternalMemberAuthentication("external", 12L)).thenReturn(authentication)

        mapOf("member" to "m:12", "external" to "e:12").forEach { (token, expected) ->
            val response = MockHttpServletResponse()
            var userIdInChain: String? = null
            filter.doFilter(request().apply { addHeader("Authorization", "Bearer $token") }, response) { _, _ ->
                userIdInChain = MDC.get(MdcLoggingFilter.USER_ID)
            }
            assertThat(response.getHeader(MdcLoggingFilter.LOG_SUBJECT_HEADER)).isEqualTo(expected)
            assertThat(userIdInChain).isEqualTo(expected)
        }
    }

    private fun request() = MockHttpServletRequest("GET", "/v1/sessions")
}
