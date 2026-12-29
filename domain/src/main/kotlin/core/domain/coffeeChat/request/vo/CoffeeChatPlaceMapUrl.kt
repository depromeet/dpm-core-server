package core.domain.coffeeChat.request.vo

import java.net.IDN
import java.text.Normalizer

/**
 * 신청에 담는 장소 지도 링크의 형식 검사.
 *
 * 장소 검색 결과의 링크를 그대로 받아야 하므로 오픈채팅 링크([StrictHttpsUrl])보다 넓게 받는다. 검색 결과의 링크는
 * 공급자가 준 업체 홈페이지 주소(http 일 수 있다)이거나, 그 값이 없을 때 서버가 상호를 URL 인코딩해 만든 지도 검색 주소다.
 * - 스킴은 http 또는 https 다. 다른 스킴(javascript, intent 등)은 거절한다.
 * - 호스트가 있어야 한다. 사용자 정보(`user@host`)가 있으면 거절한다.
 * - 포트는 생략할 수 있다. 적었다면 1 ~ 65535 의 숫자여야 한다. `host:` 처럼 콜론만 있고 숫자가 없는 표기,
 *   0 과 65535 를 넘는 값, 숫자가 아닌 값은 거절한다.
 * - 공백, 제어 문자, 화면에 보이지 않는 서식 문자(방향 전환 문자 등), 짝이 없는 서로게이트가 하나라도 있으면 거절한다.
 *   한글 같은 비 ASCII 문자는 받는다.
 * - 호스트가 오픈채팅 주소([CoffeeChatOpenChatUrl.HOST])면 거절한다. 오픈채팅 링크는 일정이 확정된 뒤에만 보여 주는
 *   값이라, 대기 중에도 보이는 지도 링크 자리에 넣어 먼저 드러내지 못하게 한다. 대소문자, 끝에 붙인 점,
 *   전각 문자, 호스트 안의 `%` 인코딩, `\` 로 경로를 시작하는 표기처럼 브라우저가 같은 호스트로 읽는 변형도 함께 막는다.
 *
 * 브라우저가 실제로 여는 주소와 어긋나지 않도록 `java.net.URI` 에 맡기지 않고 권한 부분을 직접 나눈다.
 * `URI` 는 비 ASCII 호스트를 호스트로 읽지 못하고, `\` 를 경로 구분자로 보지 않는다.
 * 링크가 실제로 열리는지, 지도 서비스의 주소인지는 확인하지 않는다.
 */
internal object CoffeeChatPlaceMapUrl {
    /** 컬럼(VARCHAR(1000)) 크기에 맞춘 기술적 한도다. 유니코드 코드포인트로 센다. */
    const val MAX_LENGTH = 1000
    private val SCHEME_PREFIXES = listOf("http://", "https://")
    private val AUTHORITY_END = charArrayOf('/', '\\', '?', '#')
    private val PORT_DIGITS = Regex("^[0-9]{1,5}$")
    private val PORT_RANGE = 1..65535

    fun isAcceptable(raw: String): Boolean {
        if (raw.isEmpty() || raw.hasUnpairedSurrogate() || raw.codePointLength() > MAX_LENGTH) return false
        if (raw.any { it.isWhitespace() || Character.isSpaceChar(it) || it.isISOControl() || it.isFormat() }) {
            return false
        }
        val prefix = SCHEME_PREFIXES.firstOrNull { raw.startsWith(it, ignoreCase = true) } ?: return false
        val afterScheme = raw.substring(prefix.length)
        val authorityEnd = afterScheme.indexOfAny(AUTHORITY_END)
        val authority = if (authorityEnd < 0) afterScheme else afterScheme.substring(0, authorityEnd)
        if ('@' in authority) return false
        val host = hostOf(authority) ?: return false
        return normalize(host)?.let { it.isNotEmpty() && it != CoffeeChatOpenChatUrl.HOST } ?: false
    }

    /** 권한 부분에서 포트를 떼어 낸 호스트. 형식이 맞지 않으면 null. */
    private fun hostOf(authority: String): String? {
        if (authority.startsWith('[')) {
            // IPv6 주소 표기. 대괄호 안이 비어 있지 않고, 뒤에는 포트만 올 수 있다.
            val end = authority.indexOf(']')
            if (end <= 1) return null
            val rest = authority.substring(end + 1)
            if (rest.isNotEmpty() && !(rest.startsWith(':') && isPort(rest.substring(1)))) return null
            return authority.substring(1, end)
        }
        val colon = authority.indexOf(':')
        if (colon < 0) return authority
        return authority.substring(0, colon).takeIf { isPort(authority.substring(colon + 1)) }
    }

    /** 콜론 뒤에 적힌 포트. 비어 있거나 숫자가 아니거나 1 ~ 65535 밖이면 포트가 아니다. */
    private fun isPort(text: String): Boolean = PORT_DIGITS.matches(text) && text.toInt() in PORT_RANGE

    /**
     * 브라우저가 호스트를 읽는 방식에 맞춰 비교용으로 바꾼다. 전각 문자와 대문자를 ASCII 소문자로 맞추고 끝의 점을 뗀다.
     * `%` 는 호스트에서 인코딩으로 풀리므로 그대로 두지 않고 거절한다. 도메인 이름으로 바꿀 수 없는 값도 거절한다.
     */
    private fun normalize(host: String): String? {
        if ('%' in host) return null
        if (':' in host) return host
        return try {
            // IDN 변환은 오래된 유니코드 표만 알아서, 그 뒤에 추가된 호환 문자(예: U+1D52)를 그대로 통과시킨다.
            // 브라우저는 이런 글자를 일반 글자로 풀어 읽으므로 먼저 호환 정규화를 한다.
            IDN.toASCII(Normalizer.normalize(host, Normalizer.Form.NFKC), IDN.ALLOW_UNASSIGNED)
                .lowercase()
                .trimEnd('.')
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun Char.isFormat(): Boolean = Character.getType(this) == Character.FORMAT.toInt()
}
