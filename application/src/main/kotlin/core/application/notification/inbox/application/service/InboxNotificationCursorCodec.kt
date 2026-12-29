package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InvalidInboxNotificationQueryException
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import java.time.Instant
import java.util.Base64

/**
 * 목록 커서를 클라이언트에 내려줄 문자열로 바꾼다. 클라이언트는 받은 값을 해석하지 않고 그대로 돌려보낸다.
 * 내용은 "발생 시각(마이크로초):ID" 를 URL 안전 Base64 로 감싼 것이다.
 */
object InboxNotificationCursorCodec {
    private const val MICROS_PER_SECOND = 1_000_000L
    private const val NANOS_PER_MICRO = 1_000L

    /** DATETIME 이 담을 수 있는 마지막 시각(9999-12-31T23:59:59Z)의 초 단위 값. */
    private const val MAX_EPOCH_SECOND = 253_402_300_799L
    private const val MAX_ENCODED_LENGTH = 64

    fun encode(cursor: InboxNotificationCursor): String {
        val micros =
            Math.addExact(
                Math.multiplyExact(cursor.occurredAt.epochSecond, MICROS_PER_SECOND),
                cursor.occurredAt.nano / NANOS_PER_MICRO,
            )
        return Base64.getUrlEncoder().withoutPadding().encodeToString("$micros:${cursor.id.value}".toByteArray())
    }

    fun decode(value: String): InboxNotificationCursor {
        if (value.isEmpty() || value.length > MAX_ENCODED_LENGTH) throw InvalidInboxNotificationQueryException()
        val parts =
            try {
                String(Base64.getUrlDecoder().decode(value)).split(":")
            } catch (e: IllegalArgumentException) {
                throw InvalidInboxNotificationQueryException()
            }
        if (parts.size != 2) throw InvalidInboxNotificationQueryException()
        val micros = parts[0].toLongOrNull() ?: throw InvalidInboxNotificationQueryException()
        val id = parts[1].toLongOrNull() ?: throw InvalidInboxNotificationQueryException()
        val epochSecond = Math.floorDiv(micros, MICROS_PER_SECOND)
        if (id <= 0 || epochSecond !in 0..MAX_EPOCH_SECOND) throw InvalidInboxNotificationQueryException()
        return InboxNotificationCursor(
            occurredAt = Instant.ofEpochSecond(epochSecond, Math.floorMod(micros, MICROS_PER_SECOND) * NANOS_PER_MICRO),
            id = InboxNotificationId(id),
        )
    }
}
