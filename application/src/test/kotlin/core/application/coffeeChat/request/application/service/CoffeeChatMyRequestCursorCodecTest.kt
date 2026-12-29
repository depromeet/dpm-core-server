package core.application.coffeeChat.request.application.service

import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Base64

class CoffeeChatMyRequestCursorCodecTest {
    @Test
    fun `커서는 정렬 시각을 마이크로초까지 담고 그대로 되돌아온다`() {
        val key = CoffeeChatMyRequestKey(Instant.parse("2026-12-29T03:00:00.123456Z"), CoffeeChatRequestId(152))

        val encoded = CoffeeChatMyRequestCursorCodec.encode(key)

        assertThat(encoded).matches("[A-Za-z0-9_-]+")
        assertThat(CoffeeChatMyRequestCursorCodec.decode(encoded)).isEqualTo(key)
    }

    @Test
    fun `마이크로초 아래는 버린다`() {
        val key = CoffeeChatMyRequestKey(Instant.parse("2026-12-29T03:00:00.123456789Z"), CoffeeChatRequestId(1))

        val decoded = CoffeeChatMyRequestCursorCodec.decode(CoffeeChatMyRequestCursorCodec.encode(key))

        assertThat(decoded.sortAt).isEqualTo(Instant.parse("2026-12-29T03:00:00.123456Z"))
    }

    @Test
    fun `해석할 수 없는 커서는 GLOBAL-400-01 이다`() {
        val invalid =
            listOf(
                "",
                "!!!",
                "not base64 at all",
                raw("abc"),
                raw("1:2:3"),
                raw("abc:1"),
                raw("1:abc"),
                raw("1798502400000000:0"),
                raw("1798502400000000:-1"),
                raw("-1:1"),
                raw("${Long.MAX_VALUE}:1"),
                raw("253402300800000000:1"),
                "A".repeat(65),
            )

        invalid.forEach { value ->
            val thrown = catchThrowable { CoffeeChatMyRequestCursorCodec.decode(value) }

            assertThat(thrown).describedAs(value).isInstanceOf(BusinessException::class.java)
            assertThat((thrown as BusinessException).getCode()).isEqualTo(GlobalExceptionCode.INVALID_INPUT)
        }
    }

    @Test
    fun `DATETIME 이 담을 수 있는 마지막 시각까지는 받는다`() {
        val decoded = CoffeeChatMyRequestCursorCodec.decode(raw("253402300799999999:9"))

        assertThat(decoded.sortAt).isEqualTo(Instant.parse("9999-12-31T23:59:59.999999Z"))
        assertThat(decoded.id).isEqualTo(CoffeeChatRequestId(9))
    }

    private fun raw(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
}
