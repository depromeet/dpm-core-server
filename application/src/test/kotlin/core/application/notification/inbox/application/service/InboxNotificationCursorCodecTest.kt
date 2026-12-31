package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InvalidInboxNotificationQueryException
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Base64

class InboxNotificationCursorCodecTest {
    @Test
    fun `마이크로초까지 담은 커서를 문자열로 바꿨다가 그대로 되돌린다`() {
        val cursor = InboxNotificationCursor(Instant.parse("2026-12-29T03:00:00.123456Z"), InboxNotificationId(152))

        val encoded = InboxNotificationCursorCodec.encode(cursor)

        assertThat(encoded).matches("^[A-Za-z0-9_-]+$")
        assertThat(InboxNotificationCursorCodec.decode(encoded)).isEqualTo(cursor)
    }

    @Test
    fun `해석할 수 없는 커서는 조회 조건 오류로 거절한다`() {
        val invalid =
            listOf(
                "",
                "!!!",
                encode("abc"),
                encode("1:2:3"),
                encode("x:1"),
                encode("1:x"),
                encode("1:0"),
                encode("1:-5"),
                encode("-1:5"),
                encode("${Long.MAX_VALUE}:5"),
                "A".repeat(65),
            )

        invalid.forEach { value ->
            assertThatThrownBy { InboxNotificationCursorCodec.decode(value) }
                .`as`(value)
                .isInstanceOf(InvalidInboxNotificationQueryException::class.java)
        }
    }

    private fun encode(raw: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
}
