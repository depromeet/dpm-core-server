package core.application.security.oauth.handler

import core.application.member.application.exception.MemberDeletedException
import core.application.security.oauth.domain.CustomOAuth2User
import core.application.security.oauth.exception.OAuthExceptionCode
import core.application.security.oauth.redirect.OAuthCallbackRedirectService
import core.application.security.oauth.token.DeviceIdResolver
import core.application.security.oauth.token.JwtTokenInjector
import core.domain.member.port.inbound.HandleMemberLoginUseCase
import core.domain.rollingPaper.port.inbound.RollingPaperLoginUseCase
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.AuthenticationSuccessHandler
import org.springframework.stereotype.Component

@Component
class CustomAuthenticationSuccessHandler(
    private val tokenInjector: JwtTokenInjector,
    private val handleMemberLoginUseCase: HandleMemberLoginUseCase,
    // 롤페 전용 로그인 유스케이스. 롤페 기능 제거 시 이 필드·분기만 삭제하면 된다.
    private val rollingPaperLoginUseCase: RollingPaperLoginUseCase,
    private val oAuthCallbackRedirectService: OAuthCallbackRedirectService,
    private val deviceIdResolver: DeviceIdResolver,
) : AuthenticationSuccessHandler {
    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication,
    ) {
        val oAuth2User = authentication.principal as CustomOAuth2User
        val deviceId = deviceIdResolver.resolve(request, response)
        val client = oAuthCallbackRedirectService.readClient(request)

        if (client == OAuthCallbackRedirectService.CLIENT_ROLLING_PAPER) {
            handleRollingPaperLogin(request, response, oAuth2User, deviceId)
        } else {
            handleMemberLogin(request, response, oAuth2User, deviceId)
        }
    }

    private fun handleMemberLogin(
        request: HttpServletRequest,
        response: HttpServletResponse,
        oAuth2User: CustomOAuth2User,
        deviceId: String?,
    ) {
        val loginResult =
            try {
                handleMemberLoginUseCase.handleLoginSuccess(oAuth2User.authAttributes, deviceId)
            } catch (exception: MemberDeletedException) {
                redirectFailure(request, response, exception.getCode().getCode())
                return
            }

        val refreshToken = loginResult.refreshToken
        if (refreshToken == null) {
            redirectFailure(request, response, OAuthExceptionCode.AUTHENTICATION_FAILED.getCode())
            return
        }
        tokenInjector.injectRefreshToken(refreshToken, response)

        completeRedirect(request, response)
    }

    private fun handleRollingPaperLogin(
        request: HttpServletRequest,
        response: HttpServletResponse,
        oAuth2User: CustomOAuth2User,
        deviceId: String?,
    ) {
        // 승인 회원과 이전 기수 활동 회원은 기존 코어 계정으로 로그인한다.
        val memberResult =
            try {
                handleMemberLoginUseCase.loginExistingMemberOnly(oAuth2User.authAttributes, deviceId)
            } catch (exception: MemberDeletedException) {
                redirectFailure(request, response, exception.getCode().getCode())
                return
            }

        if (memberResult != null) {
            val token = memberResult.refreshToken
            if (token == null) {
                redirectFailure(request, response, OAuthExceptionCode.AUTHENTICATION_FAILED.getCode())
                return
            }
            tokenInjector.invalidateAccessToken(response)
            tokenInjector.injectRefreshToken(token, response)
            // 롤페 웹에서는 회원을 새로 만들지 않으므로 항상 기존 사용자(false)다.
            completeRedirect(request, response, isNewUser = false)
            return
        }

        // 미가입자와 활동 이력이 없는 가입 대기자·반려자는 외부인으로 로그인한다.
        val loginResult =
            try {
                rollingPaperLoginUseCase.handleLoginSuccess(oAuth2User.authAttributes, deviceId)
            } catch (exception: RuntimeException) {
                redirectFailure(request, response, OAuthExceptionCode.AUTHENTICATION_FAILED.getCode())
                return
            }

        // 쿠키 인증은 accessToken을 먼저 읽으므로 이전 코어 계정의 쿠키를 함께 비운다.
        tokenInjector.invalidateAccessToken(response)
        tokenInjector.injectRefreshToken(loginResult.refreshToken, response)
        completeRedirect(request, response, isNewUser = loginResult.isNewUser)
    }

    // isNewUser 는 롤페 외부인 경로에서만 전달한다. 코어 앱 로그인은 null 로 넘겨 기존 리다이렉트 형식을 유지한다.
    private fun completeRedirect(
        request: HttpServletRequest,
        response: HttpServletResponse,
        isNewUser: Boolean? = null,
    ) {
        val redirectUri = oAuthCallbackRedirectService.buildSuccessRedirectUri(request, isNewUser)
        oAuthCallbackRedirectService.clearClientRedirectUri(response)
        response.sendRedirect(redirectUri)
    }

    private fun redirectFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        errorCode: String,
    ) {
        SecurityContextHolder.clearContext()
        request.getSession(false)?.invalidate()
        tokenInjector.invalidateRefreshToken(response)
        val redirectUri = oAuthCallbackRedirectService.buildFailureRedirectUri(request, errorCode)
        oAuthCallbackRedirectService.clearClientRedirectUri(response)
        response.sendRedirect(redirectUri)
    }
}
