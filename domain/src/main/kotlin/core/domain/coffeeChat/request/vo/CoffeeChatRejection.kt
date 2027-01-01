package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException

/**
 * 거절 사유 한 벌.
 *
 * - 사유 글([detail])은 [CoffeeChatRejectReason.CUSTOM] 일 때만 받는다. 이때는 반드시 있어야 하고 공백만으로는 안 되며
 *   1 ~ 300자다. 글자 수는 이야기와 같이 유니코드 코드포인트로 세고, 받은 그대로 저장한다.
 *   짝이 없는 서로게이트가 있으면 저장할 수 없는 글자라 거절한다.
 * - 다른 사유에는 사유 글을 붙일 수 없다. 빈 문자열도 받지 않는다.
 *
 * 저장만 하는 값이다. 저장소는 이 값을 다시 읽어 주지 않고, 신청 객체도 들고 있지 않는다.
 * 로그에 사유 글이 남지 않도록 [toString] 은 사유 종류만 내보낸다.
 */
class CoffeeChatRejection private constructor(
    val reason: CoffeeChatRejectReason,
    val detail: String?,
) {
    override fun toString(): String = "CoffeeChatRejection(reason=$reason)"

    companion object {
        const val MAX_DETAIL_LENGTH = 300

        fun of(
            reason: CoffeeChatRejectReason,
            detail: String?,
        ): CoffeeChatRejection {
            if (reason != CoffeeChatRejectReason.CUSTOM) {
                if (detail != null) violation(CoffeeChatRequestViolation.REJECT_DETAIL_NOT_ALLOWED)
                return CoffeeChatRejection(reason, null)
            }
            if (detail.isNullOrBlank()) violation(CoffeeChatRequestViolation.REJECT_DETAIL_BLANK)
            if (detail.hasUnpairedSurrogate()) violation(CoffeeChatRequestViolation.REJECT_DETAIL_MALFORMED)
            if (detail.codePointLength() > MAX_DETAIL_LENGTH) {
                violation(CoffeeChatRequestViolation.REJECT_DETAIL_TOO_LONG)
            }
            return CoffeeChatRejection(reason, detail)
        }

        private fun violation(violation: CoffeeChatRequestViolation): Nothing =
            throw InvalidCoffeeChatRequestException(violation)
    }
}
