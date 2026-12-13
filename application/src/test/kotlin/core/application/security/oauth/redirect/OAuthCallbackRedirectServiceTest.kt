package core.application.security.oauth.redirect

import core.application.security.properties.SecurityProperties
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.mock.web.MockHttpServletRequest
import java.nio.charset.StandardCharsets
import java.util.Base64

class OAuthCallbackRedirectServiceTest {
    private val redirectUriValidator = mock(OAuthRedirectUriValidator::class.java)
    private val securityProperties = SecurityProperties("/logout", SecurityProperties.Cookie("", httpOnly = true, secure = true))
    private val service =
        OAuthCallbackRedirectService(
            redirectUriValidator = redirectUriValidator,
            securityProperties = securityProperties,
            rollingPaperWebUrl = "",
        )

    // localhost origin 은 CORS 검증을 건너뛰므로 validator 없이도 쿠키에 저장된 base URL 을 그대로 쓸 수 있다.
    private fun requestWith(storedRedirectUri: String): MockHttpServletRequest {
        val request = MockHttpServletRequest()
        request.setCookies(Cookie(REDIRECT_COOKIE_NAME, encode(storedRedirectUri)))
        return request
    }

    private fun encode(value: String): String =
        Base64
            .getUrlEncoder()
            .withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    @Test
    fun `isNewUser=true 를 넘기면 성공 URL 에 authenticated=true 와 함께 붙는다`() {
        val request = requestWith("http://localhost:3000/redirect")

        val uri = service.buildSuccessRedirectUri(request, isNewUser = true)

        assertThat(uri).contains("authenticated=true", "isNewUser=true")
    }

    @Test
    fun `isNewUser=false 를 넘기면 isNewUser=false 가 붙는다`() {
        val request = requestWith("http://localhost:3000/redirect")

        val uri = service.buildSuccessRedirectUri(request, isNewUser = false)

        assertThat(uri).contains("authenticated=true", "isNewUser=false")
    }

    @Test
    fun `isNewUser 를 넘기지 않으면 코어 앱 로그인처럼 authenticated 만 붙고 isNewUser 는 없다`() {
        val request = requestWith("http://localhost:3000/redirect")

        val uri = service.buildSuccessRedirectUri(request)

        assertThat(uri).contains("authenticated=true")
        assertThat(uri).doesNotContain("isNewUser")
    }

    @Test
    fun `실패 URL 에는 errorCode 만 붙고 isNewUser 는 없다`() {
        val request = requestWith("http://localhost:3000/redirect")

        val uri = service.buildFailureRedirectUri(request, "ROLLING_PAPER-401-01")

        assertThat(uri).contains("authenticated=false", "errorCode=ROLLING_PAPER-401-01")
        assertThat(uri).doesNotContain("isNewUser")
    }

    @Test
    fun `저장된 주소에 isNewUser 가 이미 있어도 결과에는 새 값 하나만 남는다`() {
        val request = requestWith("http://localhost:3000/redirect?isNewUser=true")

        val uri = service.buildSuccessRedirectUri(request, isNewUser = false)

        assertThat(uri).contains("isNewUser=false")
        assertThat(uri).doesNotContain("isNewUser=true")
        assertThat(uri.split("isNewUser=")).hasSize(2)
    }

    companion object {
        private const val REDIRECT_COOKIE_NAME = "OAUTH2_REDIRECT_URI"
    }
}
