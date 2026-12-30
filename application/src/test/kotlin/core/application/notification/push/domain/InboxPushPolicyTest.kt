package core.application.notification.push.domain

import core.domain.notification.push.vo.InboxPushDeviceToken
import core.domain.notification.push.vo.InboxPushPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration

class InboxPushPolicyTest {
    @Test
    fun `재시도 간격은 시도할 때마다 두 배로 늘고 상한을 넘지 않는다`() {
        val delays = (1..8).map(InboxPushPolicy::retryDelayAfter)

        assertThat(delays.take(4)).containsExactly(
            Duration.ofMinutes(1),
            Duration.ofMinutes(2),
            Duration.ofMinutes(4),
            Duration.ofMinutes(8),
        )
        assertThat(delays.drop(4)).containsOnly(InboxPushPolicy.RETRY_MAX_DELAY)
        assertThat(InboxPushPolicy.retryDelayAfter(1_000)).isEqualTo(InboxPushPolicy.RETRY_MAX_DELAY)
    }

    @Test
    fun `시도 횟수는 1 이상이어야 한다`() {
        assertThatThrownBy { InboxPushPolicy.retryDelayAfter(0) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `기기는 토큰 원문이 아닌 64자 해시로 구분하고 같은 토큰은 같은 해시가 된다`() {
        val token = "ExponentPushToken[aaaaaaaaaaaaaaaaaaaaaa]"

        val hash = InboxPushDeviceToken.hash(token)

        assertThat(hash).matches("^[0-9a-f]{64}$").isNotEqualTo(token)
        assertThat(InboxPushDeviceToken.hash(token)).isEqualTo(hash)
        assertThat(InboxPushDeviceToken.hash("ExponentPushToken[bbbbbbbbbbbbbbbbbbbbbb]")).isNotEqualTo(hash)
    }

    @Test
    fun `티켓 ID 는 코드 포인트로 100자까지 저장할 수 있다`() {
        assertThat(InboxPushPolicy.MAX_TICKET_ID_LENGTH).isEqualTo(100)
        assertThat(InboxPushPolicy.isStorableTicketId("")).isTrue()
        assertThat(InboxPushPolicy.isStorableTicketId("a".repeat(100))).isTrue()
        assertThat(InboxPushPolicy.isStorableTicketId("a".repeat(101))).isFalse()
        // 보조 평면 문자는 UTF-16 으로 두 단위지만 컬럼 길이로는 한 글자다.
        assertThat(InboxPushPolicy.isStorableTicketId("\uD83D\uDE00".repeat(100))).isTrue()
        assertThat(InboxPushPolicy.isStorableTicketId("\uD83D\uDE00".repeat(101))).isFalse()
    }
}
