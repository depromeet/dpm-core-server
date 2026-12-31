package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException

/**
 * 신청자가 남기는 카카오톡 오픈채팅 링크. 일정이 확정된 뒤에 두 당사자에게만 보여 주는 값이다.
 *
 * 다른 사이트로 보내는 링크가 섞이지 않도록 `https://open.kakao.com/` 로 시작하는 주소만 받는다.
 * - 호스트는 `open.kakao.com` 과 글자까지 같아야 한다. 대문자, 끝에 점을 붙인 형태, 하위 도메인,
 *   `open.kakao.com.example.com` 처럼 앞부분만 같은 주소, 포트, 사용자 정보(`@`), http 는 모두 거절한다.
 * - 호스트 뒤에는 경로가 한 글자 이상 있어야 하고, 영문·숫자와 `- . _ ~ / % ? = & +` 만 쓸 수 있다.
 *   `@`, `\`, `:`, `#` 과 공백·제어 문자·비 ASCII 문자는 어디에 있어도 거절한다.
 * - 앞뒤 공백을 다듬어 주지 않는다. 받은 그대로 검사하고 그대로 저장한다.
 * 실제로 열려 있는 채팅방인지는 확인하지 않는다.
 *
 * 로그에 남지 않도록 [toString] 은 값을 내보내지 않는다.
 */
class CoffeeChatOpenChatUrl private constructor(
    val value: String,
) {
    override fun equals(other: Any?): Boolean = other is CoffeeChatOpenChatUrl && value == other.value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "CoffeeChatOpenChatUrl(***)"

    companion object {
        /** 컬럼(VARCHAR(255)) 크기에 맞춘 기술적 한도다. */
        const val MAX_LENGTH = 255
        const val HOST = "open.kakao.com"
        private const val PREFIX = "https://$HOST/"
        private val PATTERN = Regex("^https://open\\.kakao\\.com/[A-Za-z0-9\\-._~/%?=&+]+$")
        private const val NO_PORT = -1

        fun of(raw: String): CoffeeChatOpenChatUrl {
            if (!raw.startsWith(PREFIX) || !PATTERN.matches(raw)) invalid()
            // 문자 규칙을 통과한 값도 URL 로 다시 해석해 스킴·호스트·포트·사용자 정보를 한 번 더 확인한다.
            val uri = StrictHttpsUrl.parse(raw, MAX_LENGTH) ?: invalid()
            if (uri.host != HOST || uri.port != NO_PORT || uri.rawFragment != null) invalid()
            return CoffeeChatOpenChatUrl(raw)
        }

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(stored: String): CoffeeChatOpenChatUrl = CoffeeChatOpenChatUrl(stored)

        private fun invalid(): Nothing =
            throw InvalidCoffeeChatRequestException(CoffeeChatRequestViolation.OPEN_CHAT_URL_INVALID)
    }
}
