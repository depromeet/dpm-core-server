package core.domain.coffeeChat.talkMenu.vo

import core.domain.coffeeChat.request.vo.codePointLength
import core.domain.coffeeChat.request.vo.hasUnpairedSurrogate
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.exception.CoffeeChatTalkMenuViolation
import core.domain.coffeeChat.talkMenu.exception.InvalidCoffeeChatTalkMenuException

/**
 * 운영진이 한 번에 등록하는 토크 메뉴 한 세트. 입력 규칙을 모두 통과한 문구가 화면에 놓일 순서대로 들어 있다.
 *
 * - 개수는 정확히 [CoffeeChatTalkMenu.SET_SIZE] 개다.
 * - 문구는 앞뒤 공백을 떼고 저장한다. 같은 문구인지를 글자 그대로 비교해 메뉴를 다시 쓰므로,
 *   붙여 넣다 딸려 온 공백 때문에 다른 메뉴가 되지 않게 하기 위해서다.
 * - 문구는 비어 있을 수 없고 [CoffeeChatTalkMenu.MAX_CONTENT_LENGTH] 자(코드포인트) 이하다.
 *   짝이 없는 서로게이트와 제어 문자(줄바꿈·탭 포함), 유니코드 줄·문단 구분자(U+2028, U+2029)는 받지 않는다.
 *   화면의 한 줄짜리 이름표에 들어가는 글이다.
 * - 한 세트 안에서 같은 문구를 두 번 쓸 수 없다(공백을 뗀 뒤 글자 그대로 비교).
 */
class CoffeeChatTalkMenuSet private constructor(
    val contents: List<String>,
) {
    companion object {
        fun of(rawContents: List<String>): CoffeeChatTalkMenuSet {
            if (rawContents.size != CoffeeChatTalkMenu.SET_SIZE) violation(CoffeeChatTalkMenuViolation.COUNT_MISMATCH)
            val contents = rawContents.map(::normalize)
            if (contents.toSet().size != contents.size) violation(CoffeeChatTalkMenuViolation.CONTENT_DUPLICATED)
            return CoffeeChatTalkMenuSet(contents)
        }

        private fun normalize(raw: String): String {
            if (raw.hasUnpairedSurrogate()) violation(CoffeeChatTalkMenuViolation.CONTENT_MALFORMED)
            val content = raw.trim()
            if (content.isEmpty()) violation(CoffeeChatTalkMenuViolation.CONTENT_BLANK)
            if (content.any { it.breaksLine() }) violation(CoffeeChatTalkMenuViolation.CONTENT_MALFORMED)
            if (content.codePointLength() > CoffeeChatTalkMenu.MAX_CONTENT_LENGTH) {
                violation(CoffeeChatTalkMenuViolation.CONTENT_TOO_LONG)
            }
            return content
        }

        /** 제어 문자이거나, 제어 문자로 분류되지 않지만 줄을 나누는 문자(LINE SEPARATOR, PARAGRAPH SEPARATOR)인가. */
        private fun Char.breaksLine(): Boolean =
            isISOControl() ||
                category == CharCategory.LINE_SEPARATOR ||
                category == CharCategory.PARAGRAPH_SEPARATOR

        private fun violation(violation: CoffeeChatTalkMenuViolation): Nothing =
            throw InvalidCoffeeChatTalkMenuException(violation)
    }
}
