package core.application.security.oauth.handler

import core.application.member.application.exception.MemberDeletedException
import core.application.security.oauth.domain.CustomOAuth2User
import core.application.security.oauth.exception.OAuthExceptionCode
import core.application.security.oauth.redirect.OAuthCallbackRedirectService
import core.application.security.oauth.token.DeviceIdResolver
import core.application.security.oauth.token.JwtTokenInjector
import core.application.security.properties.SecurityProperties
import core.application.security.properties.TokenProperties
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.port.inbound.HandleMemberLoginUseCase
import core.domain.member.vo.MemberId
import core.domain.refreshToken.aggregate.RefreshToken
import core.domain.rollingPaper.port.inbound.RollingPaperLoginResult
import core.domain.rollingPaper.port.inbound.RollingPaperLoginUseCase
import core.domain.security.oauth.dto.LoginResult
import core.domain.security.oauth.dto.OAuthAttributes
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import java.time.Instant

class CustomAuthenticationSuccessHandlerTest {
    private val injector = mock(JwtTokenInjector::class.java)
    private val login = mock(HandleMemberLoginUseCase::class.java)
    private val rollingPaperLogin = mock(RollingPaperLoginUseCase::class.java)
    private val redirects = mock(OAuthCallbackRedirectService::class.java)
    private val devices = mock(DeviceIdResolver::class.java)
    private val handler = CustomAuthenticationSuccessHandler(injector, login, rollingPaperLogin, redirects, devices)
    private val request = MockHttpServletRequest()
    private val response = MockHttpServletResponse()
    private val attributes = mock(OAuthAttributes::class.java)
    private val principal = CustomOAuth2User(emptyList(), mapOf("id" to "test-id"), "id", attributes)
    private val authentication = UsernamePasswordAuthenticationToken(principal, null, emptyList())

    init {
        `when`(devices.resolve(request, response)).thenReturn("device")
    }

    @Test
    fun `롤페 외부인 로그인 시 기존 코어 액세스 쿠키를 만료시킨다`() {
        val cookies =
            JwtTokenInjector(
                TokenProperties("unused", TokenProperties.ExpirationTime(60, 600)),
                SecurityProperties("/logout", SecurityProperties.Cookie("", true, true)),
            )
        request.setCookies(Cookie("accessToken", "old-member"))
        `when`(redirects.readClient(request)).thenReturn(OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER)
        `when`(login.loginExistingMemberOnly(attributes, "device")).thenReturn(null)
        `when`(redirects.buildSuccessRedirectUri(request, true)).thenReturn("/redirect")
        `when`(rollingPaperLogin.handleLoginSuccess(attributes, "device"))
            .thenReturn(RollingPaperLoginResult("external-refresh", ExternalMemberId(1), true))

        CustomAuthenticationSuccessHandler(cookies, login, rollingPaperLogin, redirects, devices)
            .onAuthenticationSuccess(request, response, authentication)

        assertThat(response.getCookie("accessToken")?.maxAge).isZero()
        assertThat(response.getCookie("refreshToken")?.value).isEqualTo("external-refresh")
    }

    @AfterEach
    fun clearContext() = SecurityContextHolder.clearContext()

    @Test
    fun `deleted member callback returns failure without issuing token and clears authentication`() {
        `when`(login.handleLoginSuccess(attributes, "device")).thenThrow(MemberDeletedException())
        `when`(redirects.buildFailureRedirectUri(request, "MEMBER-401-02"))
            .thenReturn("https://client.example.com/?authenticated=false&errorCode=MEMBER-401-02")
        SecurityContextHolder.getContext().authentication = authentication
        request.getSession(true)

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.status).isEqualTo(302)
        assertThat(response.redirectedUrl).contains("authenticated=false", "errorCode=MEMBER-401-02")
        assertThat(SecurityContextHolder.getContext().authentication).isNull()
        assertThat(request.getSession(false)).isNull()
        verify(injector).invalidateRefreshToken(response)
        verifyNoMoreInteractions(injector)
        verify(redirects).clearClientRedirectUri(response)
    }

    @Test
    fun `login without token cannot redirect as authenticated`() {
        `when`(login.handleLoginSuccess(attributes, "device")).thenReturn(LoginResult(null))
        `when`(redirects.buildFailureRedirectUri(request, OAuthExceptionCode.AUTHENTICATION_FAILED.getCode()))
            .thenReturn("https://client.example.com/?authenticated=false")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=false")
        verify(injector).invalidateRefreshToken(response)
        verifyNoMoreInteractions(injector)
    }

    @Test
    fun `successful login still injects token and redirects`() {
        val refresh = RefreshToken.issue(MemberId(1), "test-token", "hash", "device", Instant.EPOCH, Instant.MAX)
        `when`(login.handleLoginSuccess(attributes, "device")).thenReturn(LoginResult(refresh))
        `when`(redirects.buildSuccessRedirectUri(request)).thenReturn("https://client.example.com/?authenticated=true")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=true")
        verify(injector).injectRefreshToken(refresh, response)
        verifyNoMoreInteractions(injector)
        verify(redirects).clearClientRedirectUri(response)
    }

    @Test
    fun `unexpected failures are not reported as deleted members`() {
        `when`(login.handleLoginSuccess(attributes, "device")).thenThrow(IllegalStateException("failure"))

        assertThatThrownBy { handler.onAuthenticationSuccess(request, response, authentication) }
            .isInstanceOf(IllegalStateException::class.java)
        // redirects.readClient 는 분기 검사용으로 반드시 호출되지만, 리다이렉트 URI 구성·토큰 주입은 일어나지 않아야 한다.
        verifyNoMoreInteractions(injector)
    }

    @Test
    fun `롤페 신규 외부인 성공 시 isNewUser=true 로 리다이렉트한다`() {
        `when`(redirects.readClient(request)).thenReturn(OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER)
        `when`(login.loginExistingMemberOnly(attributes, "device")).thenReturn(null)
        `when`(rollingPaperLogin.handleLoginSuccess(attributes, "device"))
            .thenReturn(RollingPaperLoginResult("external-refresh", ExternalMemberId(1), true))
        `when`(redirects.buildSuccessRedirectUri(request, true))
            .thenReturn("/redirect?authenticated=true&isNewUser=true")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=true", "isNewUser=true")
        verify(redirects).buildSuccessRedirectUri(request, true)
    }

    @Test
    fun `롤페 기존 외부인 성공 시 isNewUser=false 로 리다이렉트한다`() {
        `when`(redirects.readClient(request)).thenReturn(OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER)
        `when`(login.loginExistingMemberOnly(attributes, "device")).thenReturn(null)
        `when`(rollingPaperLogin.handleLoginSuccess(attributes, "device"))
            .thenReturn(RollingPaperLoginResult("external-refresh", ExternalMemberId(1), false))
        `when`(redirects.buildSuccessRedirectUri(request, false))
            .thenReturn("/redirect?authenticated=true&isNewUser=false")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=true", "isNewUser=false")
        verify(redirects).buildSuccessRedirectUri(request, false)
    }

    @Test
    fun `롤페 기존 회원 성공 시 외부인 유스케이스 없이 isNewUser=false 로 리다이렉트한다`() {
        val refresh = RefreshToken.issue(MemberId(1), "test-token", "hash", "device", Instant.EPOCH, Instant.MAX)
        `when`(redirects.readClient(request)).thenReturn(OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER)
        `when`(login.loginExistingMemberOnly(attributes, "device")).thenReturn(LoginResult(refresh))
        `when`(redirects.buildSuccessRedirectUri(request, false))
            .thenReturn("/redirect?authenticated=true&isNewUser=false")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=true", "isNewUser=false")
        verify(redirects).buildSuccessRedirectUri(request, false)
        verify(rollingPaperLogin, never()).handleLoginSuccess(attributes, "device")
    }

    @Test
    fun `롤페 로그인 실패 시 isNewUser 없이 errorCode 로 리다이렉트한다`() {
        `when`(redirects.readClient(request)).thenReturn(OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER)
        `when`(login.loginExistingMemberOnly(attributes, "device")).thenReturn(null)
        `when`(rollingPaperLogin.handleLoginSuccess(attributes, "device"))
            .thenThrow(IllegalStateException("boom"))
        `when`(redirects.buildFailureRedirectUri(request, OAuthExceptionCode.AUTHENTICATION_FAILED.getCode()))
            .thenReturn("/redirect?authenticated=false&errorCode=${OAuthExceptionCode.AUTHENTICATION_FAILED.getCode()}")

        handler.onAuthenticationSuccess(request, response, authentication)

        assertThat(response.redirectedUrl).contains("authenticated=false", "errorCode=")
        assertThat(response.redirectedUrl).doesNotContain("isNewUser")
    }
}
