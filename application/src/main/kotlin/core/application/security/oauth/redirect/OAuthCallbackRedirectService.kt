package core.application.security.oauth.redirect

import core.application.security.properties.SecurityProperties
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64

@Component
class OAuthCallbackRedirectService(
    private val redirectUriValidator: OAuthRedirectUriValidator,
    private val securityProperties: SecurityProperties,
    // 롤링페이퍼 웹 origin. `client=rolling-paper` 로 들어온 요청의 로그인 성공 후 돌아갈 주소.
    // 롤페 기능 종료 시 이 @Value 와 아래 `rolling-paper` 분기 두 지점만 제거하면 된다.
    @Value("\${rolling-paper.web-url:}")
    private val rollingPaperWebUrl: String = "",
) {
    fun rememberClientRedirectUri(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ) {
        val redirectUri = resolveClientRedirectUri(request) ?: return

        response.addHeader(
            SET_COOKIE_HEADER,
            buildCookie(
                name = REDIRECT_COOKIE_NAME,
                value = encode(redirectUri),
                maxAgeSeconds = REDIRECT_COOKIE_MAX_AGE_SECONDS,
            ),
        )
    }

    /**
     * 로그인 진입점([client])을 쿠키에 기록해 OAuth 성공 콜백에서 분기할 수 있게 한다.
     *
     * - `rolling-paper` : 로그인 후 롤페 웹 origin 으로 돌아가고, 성공 핸들러는 외부인 경로를 탄다.
     * - `null` 또는 알 수 없는 값: 기존 Referer 기반 동작([rememberClientRedirectUri]) 으로 폴백한다.
     *
     * 알 수 없는 [client] 를 조용히 무시해 폴백을 유지하는 이유는, 신규 클라이언트 식별값이
     * 서버에 등록되기 전에도 코어 로그인이 깨지지 않게 하기 위함이다.
     */
    fun rememberClient(
        request: HttpServletRequest,
        response: HttpServletResponse,
        client: String?,
    ) {
        if (client == CLIENT_ROLLING_PAPER && rollingPaperWebUrl.isNotBlank()) {
            // Referer/Origin 기반으로 먼저 시도해 로컬·dev·운영 모든 환경에서 출발지로 돌아간다.
            // Referer 가 없거나 허용 목록 외 origin 이면 서버 설정값으로 폴백한다.
            val redirectUri =
                listOfNotNull(request.getHeader(REFERER), request.getHeader(ORIGIN))
                    .firstNotNullOfOrNull { toAppOriginRedirect(it, ROLLING_PAPER_REDIRECT_PATH) }
                    ?: toAppOriginRedirect(rollingPaperWebUrl, ROLLING_PAPER_REDIRECT_PATH)
                    ?: rollingPaperWebUrl

            response.addHeader(
                SET_COOKIE_HEADER,
                buildCookie(
                    name = REDIRECT_COOKIE_NAME,
                    value = encode(redirectUri),
                    maxAgeSeconds = REDIRECT_COOKIE_MAX_AGE_SECONDS,
                ),
            )
            response.addHeader(
                SET_COOKIE_HEADER,
                buildCookie(
                    name = CLIENT_COOKIE_NAME,
                    value = client,
                    maxAgeSeconds = CLIENT_COOKIE_MAX_AGE_SECONDS,
                ),
            )
            return
        }
        rememberClientRedirectUri(request, response)
    }

    /**
     * OAuth 성공 콜백에서 진입점을 확인할 때 쓴다. 쿠키가 없으면 null.
     */
    fun readClient(request: HttpServletRequest): String? =
        request.cookies
            ?.firstOrNull { it.name == CLIENT_COOKIE_NAME }
            ?.value
            ?.takeIf { it.isNotBlank() }

    // isNewUser 는 롤페 웹 성공 콜백에서만 넘겨 받는다. null 이면 코어 앱 로그인과 완전히 동일한 URL 을 만든다.
    fun buildSuccessRedirectUri(
        request: HttpServletRequest,
        isNewUser: Boolean? = null,
    ): String =
        buildRedirectUri(
            baseRedirectUri = loadClientRedirectUri(request) ?: buildDefaultRedirectUri(request),
            authenticated = true,
            errorCode = null,
            isNewUser = isNewUser,
        )

    fun buildFailureRedirectUri(
        request: HttpServletRequest,
        errorCode: String,
    ): String =
        buildRedirectUri(
            baseRedirectUri = loadClientRedirectUri(request) ?: buildDefaultRedirectUri(request),
            authenticated = false,
            errorCode = errorCode,
        )

    fun clearClientRedirectUri(response: HttpServletResponse) {
        response.addHeader(
            SET_COOKIE_HEADER,
            buildCookie(
                name = REDIRECT_COOKIE_NAME,
                value = "",
                maxAgeSeconds = 0,
            ),
        )
        // 진입점 쿠키도 함께 지운다.
        response.addHeader(
            SET_COOKIE_HEADER,
            buildCookie(
                name = CLIENT_COOKIE_NAME,
                value = "",
                maxAgeSeconds = 0,
            ),
        )
    }

    private fun resolveClientRedirectUri(request: HttpServletRequest): String? =
        listOfNotNull(request.getHeader(REFERER), request.getHeader(ORIGIN))
            .firstNotNullOfOrNull(::toAppOriginRedirect)

    private fun loadClientRedirectUri(request: HttpServletRequest): String? =
        request.cookies
            ?.firstOrNull { it.name == REDIRECT_COOKIE_NAME }
            ?.value
            ?.takeIf { it.isNotBlank() }
            ?.let(::decode)
            ?.let(::validateStoredRedirectUri)

    // 쿠키에 저장된 URL 은 이미 서버가 직접 쓴 값(코어 origin + "/" 또는 롤페 origin + "/redirect")이므로
    // origin 허용 여부만 검증하고 path 는 유지한다.
    // toAppOriginRedirect 로 다시 가공하면 롤페의 "/redirect" 가 "/" 로 돌아가 FE 가 콜백 페이지로 가지 못한다.
    private fun validateStoredRedirectUri(candidate: String): String? =
        runCatching {
            val uri = URI.create(candidate)
            val host = uri.host.lowercase()

            require(host !in DISALLOWED_REDIRECT_HOSTS && DISALLOWED_REDIRECT_PREFIXES.none(host::startsWith)) {
                "Disallowed OAuth browser redirect target: $host"
            }

            if (host != "localhost" && host != "127.0.0.1" && host != "::1") {
                redirectUriValidator.validate(candidate)
            }

            candidate
        }.getOrNull()

    /**
     * Remember only the FE origin root ("https://host:port/").
     * Using the full Referer would bounce users back to /login after Kakao OAuth.
     */
    private fun toAppOriginRedirect(
        candidate: String,
        path: String = "/",
    ): String? =
        runCatching {
            val uri = URI.create(candidate)
            val host = uri.host.lowercase()

            require(host !in DISALLOWED_REDIRECT_HOSTS && DISALLOWED_REDIRECT_PREFIXES.none(host::startsWith)) {
                "Disallowed OAuth browser redirect target: $host"
            }

            // localhost는 개발 환경이므로 CORS 화이트리스트 없이 허용한다.
            if (host != "localhost" && host != "127.0.0.1" && host != "::1") {
                redirectUriValidator.validate(candidate)
            }

            URI(uri.scheme, uri.authority, path, null, null).toString()
        }.getOrNull()

    private fun buildRedirectUri(
        baseRedirectUri: String,
        authenticated: Boolean,
        errorCode: String?,
        isNewUser: Boolean? = null,
    ): String {
        val builder =
            UriComponentsBuilder
                .fromUriString(baseRedirectUri)
                .replaceQueryParam(AUTHENTICATED_PARAM)
                .replaceQueryParam(ERROR_CODE_PARAM)
                .replaceQueryParam(IS_NEW_USER_PARAM)
                .queryParam(AUTHENTICATED_PARAM, authenticated)

        if (errorCode != null) {
            builder.queryParam(ERROR_CODE_PARAM, errorCode)
        }

        // 값이 있을 때만 붙인다. null 이면 기존 URL 형식을 그대로 유지한다.
        if (isNewUser != null) {
            builder.queryParam(IS_NEW_USER_PARAM, isNewUser)
        }

        return builder
            .build()
            .encode()
            .toUriString()
    }

    private fun buildDefaultRedirectUri(request: HttpServletRequest): String {
        val requestHost = request.serverName.lowercase()

        return when {
            requestHost == "localhost" || requestHost == "127.0.0.1" || requestHost == "::1" ->
                // Prefer remembered FE origin cookie; this is only a last-resort fallback.
                "https://local-admin.depromeet.shop:3020/"
            requestHost.startsWith("api.") ->
                "https://${requestHost.replaceFirst("api.", "core.")}/"
            requestHost.startsWith("local-api.") ->
                "https://${requestHost.replaceFirst("local-api.", "local-core.")}/"
            requestHost.startsWith("dev-api.") ->
                "https://${requestHost.replaceFirst("dev-api.", "dev-core.")}/"
            else -> {
                val portSuffix =
                    when {
                        request.serverPort <= 0 -> ""
                        request.scheme == "http" && request.serverPort == 80 -> ""
                        request.scheme == "https" && request.serverPort == 443 -> ""
                        else -> ":${request.serverPort}"
                    }
                "${request.scheme}://$requestHost$portSuffix/"
            }
        }
    }

    private fun buildCookie(
        name: String,
        value: String,
        maxAgeSeconds: Long,
    ): String {
        // SameSite=None requires Secure. On local HTTP (secure=false) use Lax so the
        // browser actually stores OAUTH2_REDIRECT_URI and returns to the right FE.
        val secure = securityProperties.cookie.secure
        val sameSite = if (secure) SAME_SITE_NONE else SAME_SITE_LAX
        val builder =
            ResponseCookie
                .from(name, value)
                .path("/")
                .httpOnly(true)
                .secure(secure)
                .sameSite(sameSite)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))

        resolveCookieDomain()?.let(builder::domain)

        return builder.build().toString()
    }

    private fun resolveCookieDomain(): String? {
        val configuredDomain = securityProperties.cookie.domain.trim()
        if (configuredDomain.isBlank() || configuredDomain.equals("localhost", ignoreCase = true)) {
            return null
        }

        return configuredDomain.removePrefix(".")
    }

    private fun encode(value: String): String =
        Base64
            .getUrlEncoder()
            .withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decode(value: String): String = String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)

    companion object {
        private const val SET_COOKIE_HEADER = "Set-Cookie"
        private const val REDIRECT_COOKIE_NAME = "OAUTH2_REDIRECT_URI"
        private const val REDIRECT_COOKIE_MAX_AGE_SECONDS = 180L
        private const val CLIENT_COOKIE_NAME = "OAUTH2_CLIENT"
        private const val CLIENT_COOKIE_MAX_AGE_SECONDS = 180L
        const val CLIENT_ROLLING_PAPER = "rolling-paper"
        private const val ROLLING_PAPER_REDIRECT_PATH = "/redirect"
        private const val REFERER = "Referer"
        private const val ORIGIN = "Origin"
        private const val SAME_SITE_NONE = "None"
        private const val SAME_SITE_LAX = "Lax"
        private const val AUTHENTICATED_PARAM = "authenticated"
        private const val ERROR_CODE_PARAM = "errorCode"
        private const val IS_NEW_USER_PARAM = "isNewUser"

        private val DISALLOWED_REDIRECT_HOSTS =
            setOf(
                "appleid.apple.com",
                "kauth.kakao.com",
            )

        private val DISALLOWED_REDIRECT_PREFIXES =
            setOf(
                "api.",
                "local-api.",
            )
    }
}
