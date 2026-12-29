package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException

/**
 * 같은 신청을 다시 보냈을 때 한 건만 만들기 위해 클라이언트가 붙이는 요청 키. 신청자 한 명 안에서만 유일하면 된다.
 *
 * UUID 표기(8-4-4-4-12, 16진수)만 받는다. 길이와 문자를 고정해 임의의 긴 값이나 제어 문자가 저장되지 않게 한다.
 * 대소문자만 다른 값은 같은 키로 보도록 소문자로 맞춰 저장한다.
 */
@JvmInline
value class CoffeeChatRequestKey private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        const val LENGTH = 36
        private val PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun of(raw: String): CoffeeChatRequestKey {
            if (raw.length != LENGTH || !PATTERN.matches(raw)) {
                throw InvalidCoffeeChatRequestException(CoffeeChatRequestViolation.REQUEST_KEY_INVALID)
            }
            return CoffeeChatRequestKey(raw.lowercase())
        }

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(stored: String): CoffeeChatRequestKey = CoffeeChatRequestKey(stored)
    }
}
