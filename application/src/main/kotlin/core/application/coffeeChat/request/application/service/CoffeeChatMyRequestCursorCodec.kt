package core.application.coffeeChat.request.application.service

import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import java.time.Instant
import java.util.Base64

/**
 * 내 커피챗 목록의 커서를 클라이언트에 내려줄 문자열로 바꾼다. 클라이언트는 받은 값을 해석하지 않고 그대로 돌려보낸다.
 * 알림함 목록의 커서와 같은 방식이다: "정렬 시각(마이크로초):신청 ID" 를 URL 안전 Base64 로 감싼다.
 * 해석할 수 없는 값은 GLOBAL-400-01 이다.
 *
 * 커서는 목록 안의 위치일 뿐 권한이 아니다. 어떤 값을 보내도 조회 대상은 로그인한 회원이 당사자인 신청으로 한정된다.
 * 어느 목록의 커서인지는 담지 않는다. 다른 목록에서 받은 커서를 보내면 오류가 아니라 그 시각·신청 ID 를 위치로 삼아
 * 요청한 목록을 읽는다(읽는 대상과 조건은 요청한 목록의 것 그대로다).
 */
object CoffeeChatMyRequestCursorCodec {
    private const val MICROS_PER_SECOND = 1_000_000L
    private const val NANOS_PER_MICRO = 1_000L

    /** DATETIME 이 담을 수 있는 마지막 시각(9999-12-31T23:59:59Z)의 초 단위 값. */
    private const val MAX_EPOCH_SECOND = 253_402_300_799L
    private const val MAX_ENCODED_LENGTH = 64

    fun encode(key: CoffeeChatMyRequestKey): String {
        val micros =
            Math.addExact(
                Math.multiplyExact(key.sortAt.epochSecond, MICROS_PER_SECOND),
                key.sortAt.nano / NANOS_PER_MICRO,
            )
        return Base64.getUrlEncoder().withoutPadding().encodeToString("$micros:${key.id.value}".toByteArray())
    }

    fun decode(value: String): CoffeeChatMyRequestKey {
        if (value.isEmpty() || value.length > MAX_ENCODED_LENGTH) throw invalid()
        val parts =
            try {
                String(Base64.getUrlDecoder().decode(value)).split(":")
            } catch (e: IllegalArgumentException) {
                throw invalid()
            }
        if (parts.size != 2) throw invalid()
        val micros = parts[0].toLongOrNull() ?: throw invalid()
        val id = parts[1].toLongOrNull() ?: throw invalid()
        val epochSecond = Math.floorDiv(micros, MICROS_PER_SECOND)
        if (id <= 0 || epochSecond !in 0..MAX_EPOCH_SECOND) throw invalid()
        return CoffeeChatMyRequestKey(
            sortAt = Instant.ofEpochSecond(epochSecond, Math.floorMod(micros, MICROS_PER_SECOND) * NANOS_PER_MICRO),
            id = CoffeeChatRequestId(id),
        )
    }

    private fun invalid(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)
}
