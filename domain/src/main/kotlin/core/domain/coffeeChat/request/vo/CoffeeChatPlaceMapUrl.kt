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
 *   UTF-16 두 칸으로 적히는 글자도 놓치지 않도록 코드포인트 단위로 본다. 한글 같은 비 ASCII 문자는 받는다.
 * - 호스트가 오픈채팅 주소([CoffeeChatOpenChatUrl.HOST])면 거절한다. 오픈채팅 링크는 일정이 확정된 뒤에만 보여 주는
 *   값이라, 대기 중에도 보이는 지도 링크 자리에 넣어 먼저 드러내지 못하게 한다. 대소문자, 끝에 붙인 점,
 *   전각 문자, 호스트 안의 `%` 인코딩, `\` 로 경로를 시작하는 표기처럼 브라우저가 같은 호스트로 읽는 변형도 함께 막는다.
 *   브라우저가 호스트에서 없는 것으로 읽는 글자(이형 선택자 등)를 끼운 호스트는 어떤 호스트든 거절한다.
 *   서버의 유니코드 표에 없는 글자가 있는 호스트도 거절한다. 새 표를 쓰는 브라우저가 어떤 글자로 읽을지 알 수 없다.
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

    /**
     * 유니코드의 Default_Ignorable_Code_Point. 브라우저는 호스트를 읽을 때 이 글자들을 없는 것으로 다루거나 주소로 받지 않는다.
     * `java.net.IDN` 은 오래된 유니코드 표에 없는 글자(예: U+E0100, U+180F)를 지우지 않고 남겨서, 이런 글자를 끼운 호스트가
     * 브라우저에서는 오픈채팅 주소인데 여기서는 다른 호스트로 보인다. 정상 도메인 이름에는 쓰이지 않으므로 호스트에서는 모두 거절한다.
     */
    private val HOST_IGNORABLE_CODE_POINTS =
        listOf(
            0x00AD..0x00AD,
            0x034F..0x034F,
            0x061C..0x061C,
            0x115F..0x1160,
            0x17B4..0x17B5,
            0x180B..0x180F,
            0x200B..0x200F,
            0x202A..0x202E,
            0x2060..0x206F,
            0x3164..0x3164,
            0xFE00..0xFE0F,
            0xFEFF..0xFEFF,
            0xFFA0..0xFFA0,
            0xFFF0..0xFFF8,
            0x1BCA0..0x1BCA3,
            0x1D173..0x1D17A,
            0xE0000..0xE0FFF,
        )

    fun isAcceptable(raw: String): Boolean {
        if (raw.isEmpty() || raw.hasUnpairedSurrogate() || raw.codePointLength() > MAX_LENGTH) return false
        if (raw.codePoints().anyMatch(::isBlankOrInvisible)) return false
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
        if (host.codePoints().anyMatch { codePoint -> HOST_IGNORABLE_CODE_POINTS.any { codePoint in it } }) return null
        // 이 JDK 의 유니코드 표에 없는 글자는 정규화로 풀리지 않는다. 뒤에 추가된 호환 문자(예: U+1CCE4)로 오픈채팅 주소를 적으면
        // 새 표를 쓰는 브라우저에서만 같은 호스트가 되므로, 글자를 하나씩 더하지 않고 모르는 글자를 모두 거절한다.
        if (host.codePoints().anyMatch { Character.getType(it) == Character.UNASSIGNED.toInt() }) return null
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

    /** 공백, 제어 문자, 서식 문자. `Char` 가 아니라 코드포인트로 보므로 기본 다국어 평면 밖의 서식 문자(U+1BCA0 등)도 걸린다. */
    private fun isBlankOrInvisible(codePoint: Int): Boolean =
        Character.isWhitespace(codePoint) ||
            Character.isSpaceChar(codePoint) ||
            Character.isISOControl(codePoint) ||
            Character.getType(codePoint) == Character.FORMAT.toInt()
}
