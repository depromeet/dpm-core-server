package core.application.common.logging

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

/**
 * 요청 정보를 MDC 에 담아 로그와 Discord 알림에서 맥락을 볼 수 있게 한다.
 *
 * 이게 없으면 알림에 예외 이름만 남아 어떤 API 의 어떤 요청이 터졌는지 알 수 없다.
 * 스레드 풀은 재사용되므로 요청이 끝나면 반드시 지운다.
 */
class MdcLoggingFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        try {
            MDC.put(REQUEST_ID, UUID.randomUUID().toString().substring(0, REQUEST_ID_LENGTH))
            MDC.put(HTTP_METHOD, request.method)
            MDC.put(REQUEST_URI, requestUriWithQuery(request))
            MDC.put(CLIENT_IP, request.remoteAddr.orEmpty())

            filterChain.doFilter(request, response)
        } finally {
            KEYS.forEach(MDC::remove)
        }
    }

    private fun requestUriWithQuery(request: HttpServletRequest): String =
        request.queryString
            ?.let { "${request.requestURI}?${maskQuery(it)}" }
            ?: request.requestURI

    /** OAuth 콜백의 code 처럼 쿼리로 오는 인증값이 콘솔·journal 에 평문으로 남지 않게 한다. */
    private fun maskQuery(query: String): String = SENSITIVE_QUERY.replace(query) { "${it.groupValues[1]}=***" }

    companion object {
        const val REQUEST_ID = "requestId"
        const val HTTP_METHOD = "httpMethod"
        const val REQUEST_URI = "requestUri"
        const val CLIENT_IP = "clientIp"

        /**
         * 이 필터는 인증보다 먼저 돌기 때문에 여기서는 채울 수 없다.
         * JwtAuthenticationFilter 가 인증에 성공한 뒤에 넣고, 정리는 바깥에 있는 이 필터가 맡는다.
         * 값은 회원이면 m:{id}, 롤링페이퍼 외부인이면 e:{id} 이다.
         */
        const val MEMBER_ID = "memberId"

        /** 콘솔·journal 패턴용. [MEMBER_ID] 와 같은 값. */
        const val USER_ID = "userId"

        /** 로그인 사용자의 표시 이메일(없으면 signupEmail). 비로그인이면 비움. */
        const val USER_EMAIL = "userEmail"

        /** [MEMBER_ID] 와 같은 값을 nginx 에 넘기는 응답 헤더. nginx 가 access.log 에 남기고 클라이언트에는 숨긴다. */
        const val LOG_SUBJECT_HEADER = "X-Log-Subject"

        private const val REQUEST_ID_LENGTH = 8
        private val SENSITIVE_QUERY =
            Regex("(?i)(?<=^|&)(code|state|token|id_?token|access_?token|refresh_?token|client_secret)=[^&]*")
        private val KEYS = listOf(REQUEST_ID, HTTP_METHOD, REQUEST_URI, CLIENT_IP, MEMBER_ID, USER_ID, USER_EMAIL)
    }
}
