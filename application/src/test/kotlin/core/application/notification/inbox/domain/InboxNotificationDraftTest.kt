package core.application.notification.inbox.domain

import core.application.support.InboxNotificationFixtures.draft
import core.application.support.TestInboxNotificationType
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class InboxNotificationDraftTest {
    private val occurredAt = Instant.parse("2026-12-29T03:00:00Z")

    @Test
    fun `영역은 유형에서 정해지고 발생 시각은 마이크로초로 자른다`() {
        val result =
            draft(
                type = TestInboxNotificationType.GATHERING_INVITED,
                occurredAt = Instant.parse("2026-12-29T03:00:00.123456789Z"),
                dedupKey = "gathering:invited:7",
            )

        assertThat(result.area).isEqualTo(InboxNotificationArea.GATHERING)
        assertThat(result.type).isEqualTo("GATHERING_INVITED")
        assertThat(result.occurredAt).isEqualTo(Instant.parse("2026-12-29T03:00:00.123456Z"))
        assertThat(result.pushRequested).isFalse()
        assertThat(result.payload).isEmpty()
    }

    @Test
    fun `제목이 비었거나 제목·본문이 길이 제한을 넘으면 만들 수 없다`() {
        assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = "k", title = " ") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            draft(occurredAt = occurredAt, dedupKey = "k", title = "가".repeat(InboxNotificationDraft.MAX_TITLE_LENGTH + 1))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            draft(occurredAt = occurredAt, dedupKey = "k", body = "가".repeat(InboxNotificationDraft.MAX_BODY_LENGTH + 1))
        }.isInstanceOf(IllegalArgumentException::class.java)

        val longest =
            draft(
                occurredAt = occurredAt,
                dedupKey = "k",
                title = "가".repeat(InboxNotificationDraft.MAX_TITLE_LENGTH),
                body = "가".repeat(InboxNotificationDraft.MAX_BODY_LENGTH),
            )
        assertThat(longest.title).hasSize(InboxNotificationDraft.MAX_TITLE_LENGTH)
    }

    @Test
    fun `중복 방지 키는 소문자·숫자와 콜론·밑줄·점·하이픈만 쓰고 150자를 넘지 않는다`() {
        // DB 는 대소문자를 구분하지 않고 비교하므로 대문자가 섞인 키는 처음부터 받지 않는다.
        listOf(
            "",
            "키",
            "a b",
            "a/b",
            "Coffee-chat:request:31",
            "coffee-chat:request:31:REQUESTED",
            "a".repeat(InboxNotificationDraft.MAX_DEDUP_KEY_LENGTH + 1),
        ).forEach { key ->
            assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = key) }
                .`as`(key)
                .isInstanceOf(IllegalArgumentException::class.java)
        }

        val accepted = "coffee-chat:request:31:round.2:request_received"
        assertThat(draft(occurredAt = occurredAt, dedupKey = accepted).dedupKey).isEqualTo(accepted)
        assertThat(
            draft(occurredAt = occurredAt, dedupKey = "a".repeat(InboxNotificationDraft.MAX_DEDUP_KEY_LENGTH)).dedupKey,
        ).hasSize(InboxNotificationDraft.MAX_DEDUP_KEY_LENGTH)
    }

    @Test
    fun `유형과 원본 종류는 대문자·숫자·밑줄 이름만 받고 원본 ID 는 양수여야 한다`() {
        val lowerCaseType =
            object : InboxNotificationType {
                override val area = InboxNotificationArea.COFFEE_CHAT
                override val code = "request_received"
            }
        assertThatThrownBy { draft(type = lowerCaseType, occurredAt = occurredAt, dedupKey = "k") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { InboxNotificationTarget(type = "coffee-chat", id = 1) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { InboxNotificationTarget(type = "COFFEE_CHAT_REQUEST", id = 0) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `부가 값은 개수·키 형식·값 길이가 제한되고 제어 문자를 담을 수 없다`() {
        val tooMany = (1..InboxNotificationDraft.MAX_PAYLOAD_ENTRIES + 1).associate { "key$it" to "v" }
        assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = "k", payload = tooMany) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = "k", payload = mapOf("잘못된 키" to "v")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            draft(
                occurredAt = occurredAt,
                dedupKey = "k",
                payload = mapOf("note" to "가".repeat(InboxNotificationDraft.MAX_PAYLOAD_VALUE_LENGTH + 1)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = "k", payload = mapOf("note" to "a\nb")) }
            .isInstanceOf(IllegalArgumentException::class.java)

        val accepted = draft(occurredAt = occurredAt, dedupKey = "k", payload = mapOf("round" to "2", "senderName" to "홍길동"))
        assertThat(accepted.payload).containsEntry("round", "2").containsEntry("senderName", "홍길동")
    }

    @Test
    fun `부가 값에 URL 이 들어 있으면 만들 수 없다`() {
        listOf("https://open.kakao.com/o/abc", "kakaoopen://join?l=abc", "자세한 내용은 http://example.com 참고").forEach { value ->
            assertThatThrownBy { draft(occurredAt = occurredAt, dedupKey = "k", payload = mapOf("link" to value)) }
                .`as`(value)
                .isInstanceOf(IllegalArgumentException::class.java)
        }

        // 주소 모양이 아닌 값은 콜론이나 빗금이 있어도 받는다.
        val accepted = draft(occurredAt = occurredAt, dedupKey = "k", payload = mapOf("time" to "12/30 19:00", "place" to "강남역 2번 출구"))
        assertThat(accepted.payload).containsEntry("time", "12/30 19:00")
    }
}
