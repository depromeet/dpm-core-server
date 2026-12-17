package core.application.common.logging

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class MdcLoggingFilterTest {
    @Test
    fun `쿼리의 인증값은 가리고 나머지는 그대로 남긴다`() {
        assertThat(loggedUri("/login/oauth2/code/kakao", "code=abc&state=xyz"))
            .isEqualTo("/login/oauth2/code/kakao?code=***&state=***")
        assertThat(loggedUri("/v1/x", "page=1&accessToken=abc&refresh_token=def&size=20"))
            .isEqualTo("/v1/x?page=1&accessToken=***&refresh_token=***&size=20")
    }

    @Test
    fun `이름에 인증 키워드가 섞였을 뿐인 쿼리와 쿼리 없는 요청은 건드리지 않는다`() {
        assertThat(loggedUri("/v1/x", "zipcode=123&page=1")).isEqualTo("/v1/x?zipcode=123&page=1")
        assertThat(loggedUri("/v1/x", null)).isEqualTo("/v1/x")
    }

    @Test
    fun `요청이 끝나면 인증 필터가 넣은 사용자 값까지 지운다`() {
        MdcLoggingFilter().doFilter(MockHttpServletRequest("GET", "/v1/x"), MockHttpServletResponse()) { _, _ ->
            MDC.put(MdcLoggingFilter.MEMBER_ID, "m:1")
            MDC.put(MdcLoggingFilter.USER_ID, "m:1")
        }

        assertThat(MDC.get(MdcLoggingFilter.REQUEST_URI)).isNull()
        assertThat(MDC.get(MdcLoggingFilter.MEMBER_ID)).isNull()
        assertThat(MDC.get(MdcLoggingFilter.USER_ID)).isNull()
    }

    private fun loggedUri(
        path: String,
        query: String?,
    ): String? {
        var logged: String? = null
        val request = MockHttpServletRequest("GET", path).apply { queryString = query }
        MdcLoggingFilter().doFilter(request, MockHttpServletResponse()) { _, _ ->
            logged = MDC.get(MdcLoggingFilter.REQUEST_URI)
        }
        return logged
    }
}
