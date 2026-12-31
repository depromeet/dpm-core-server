package core.domain.coffeeChat.request.vo

import java.net.URI
import java.net.URISyntaxException

/**
 * 오픈채팅 링크([CoffeeChatOpenChatUrl])를 저장하기 전에 거르는 규칙. 통과한 값만 [URI] 로 돌려준다.
 * 장소 지도 링크는 검색 결과를 그대로 받아야 해서 이보다 넓은 규칙([CoffeeChatPlaceMapUrl])을 쓴다.
 *
 * - 앞뒤를 다듬지 않는다. 공백·제어 문자·한글 같은 비 ASCII 문자가 하나라도 있으면 거절한다.
 *   눈에 보이지 않는 문자나 모양이 비슷한 다른 문자로 주소를 속이는 입력을 통째로 막기 위해서다.
 * - 소문자 `https://` 로 시작해야 한다. http 와 다른 스킴(javascript, intent 등)은 거절한다.
 * - 사용자 정보(`user@host`)가 있으면 거절한다. 앞부분을 믿을 만한 주소처럼 꾸미는 데 쓰이기 때문이다.
 * - 호스트를 읽을 수 없으면 거절한다.
 */
internal object StrictHttpsUrl {
    private const val SCHEME = "https"
    private const val PREFIX = "$SCHEME://"
    private const val FIRST_PRINTABLE_ASCII = 0x21
    private const val LAST_PRINTABLE_ASCII = 0x7E

    fun parse(
        raw: String,
        maxLength: Int,
    ): URI? {
        if (raw.isEmpty() || raw.length > maxLength) return null
        if (raw.any { it.code !in FIRST_PRINTABLE_ASCII..LAST_PRINTABLE_ASCII }) return null
        if (!raw.startsWith(PREFIX)) return null
        val uri =
            try {
                URI(raw)
            } catch (e: URISyntaxException) {
                return null
            }
        if (uri.scheme != SCHEME || uri.rawUserInfo != null) return null
        if (uri.host.isNullOrEmpty()) return null
        return uri
    }
}
