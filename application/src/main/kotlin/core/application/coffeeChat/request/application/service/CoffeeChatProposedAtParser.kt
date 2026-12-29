package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/**
 * 요청 본문의 일시 문자열을 읽는다. 신청의 후보 일시와 수락할 때 고른 후보 일시가 같은 규칙을 쓴다.
 *
 * UTC 오프셋이 붙은 ISO-8601 문자열만 받는다(예: 2027-01-04T19:00:00+09:00, 2027-01-04T10:00:00Z).
 * 오프셋이 없는 값은 어느 시간대인지 알 수 없어 거절한다. 오프셋이 있으므로 어떤 오프셋으로 보내도 같은 순간을 가리키고,
 * 요일과 30분 단위는 서버가 KST 로 바꿔 판단한다. 형식에 맞지 않으면 COFFEE_CHAT_REQUEST-400-02 다.
 */
internal object CoffeeChatProposedAtParser {
    private const val MAX_TEXT_LENGTH = 40
    private val MAX_PROPOSED_AT: Instant = Instant.parse("9999-01-01T00:00:00Z")

    fun parse(text: String): Instant {
        if (text.length > MAX_TEXT_LENGTH) throw invalidFormat()
        val instant =
            try {
                OffsetDateTime.parse(text).toInstant()
            } catch (e: DateTimeException) {
                throw invalidFormat()
            }
        // DATETIME 컬럼에 담을 수 없는 먼 미래는 형식 오류로 본다. 과거 값은 뒤에서 "현재보다 뒤" 검사가 거른다.
        if (!instant.isBefore(MAX_PROPOSED_AT)) throw invalidFormat()
        return instant
    }

    private fun invalidFormat(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.INVALID_PROPOSED_TIME_FORMAT)
}
