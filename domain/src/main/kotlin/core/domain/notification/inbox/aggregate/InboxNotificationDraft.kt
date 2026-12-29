package core.domain.notification.inbox.aggregate

import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationType
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 알림함에 기록할 알림 한 건의 내용. 수신자는 기록할 때 따로 넘긴다.
 *
 * 제목과 본문은 기록 시점의 문구를 그대로 보관하며 원본이 바뀌어도 다시 만들지 않는다.
 * [payload] 는 화면 이동이나 표시에 필요한 짧은 식별 값만 담는다.
 * 오픈채팅 링크, 거절 사유, 후기 원문처럼 당사자만 봐야 하는 값은 제목·본문·[payload] 어디에도 넣지 않는다.
 * 그런 값은 알림을 눌렀을 때 원본 도메인이 권한을 다시 확인하고 내려준다.
 * 링크가 실수로 복사되지 않도록 [payload] 값에 URL(`://`)이 들어 있으면 만들지 않는다.
 *
 * @property dedupKey 같은 사건을 가리키는 키. 수신자와 영역이 같고 이 키가 같은 알림은 한 건만 남는다.
 *   소문자·숫자와 `:` `_` `.` `-` 만 쓴다. 원본 ID 와 사건 이름처럼 저장된 값으로 만들어
 *   같은 사건을 언제 다시 기록해도 같은 키가 나와야 한다. 현재 시각이나 난수는 넣지 않는다.
 * @property pushRequested OS 푸시도 함께 보내려는 알림인지 여부. 알림함 저장과는 무관하다.
 */
class InboxNotificationDraft private constructor(
    val area: InboxNotificationArea,
    val type: String,
    val category: InboxNotificationCategory,
    val target: InboxNotificationTarget,
    val title: String,
    val body: String,
    val occurredAt: Instant,
    val dedupKey: String,
    val pushRequested: Boolean,
    val payload: Map<String, String>,
) {
    companion object {
        const val MAX_TITLE_LENGTH = 100
        const val MAX_BODY_LENGTH = 500
        const val MAX_DEDUP_KEY_LENGTH = 150
        const val MAX_PAYLOAD_ENTRIES = 10
        const val MAX_PAYLOAD_VALUE_LENGTH = 80

        private val TYPE_PATTERN = Regex("^[A-Z][A-Z0-9_]{0,49}$")
        private val DEDUP_KEY_PATTERN = Regex("^[a-z0-9:_.\\-]{1,$MAX_DEDUP_KEY_LENGTH}$")
        private val PAYLOAD_KEY_PATTERN = Regex("^[A-Za-z][A-Za-z0-9_]{0,29}$")
        private const val URL_SCHEME_SEPARATOR = "://"

        /**
         * 형식에 맞지 않는 값은 호출한 쪽의 코드 오류이므로 [IllegalArgumentException] 을 던진다.
         * 발생 시각은 DB 정밀도(마이크로초)에 맞춰 자른다.
         */
        fun of(
            type: InboxNotificationType,
            category: InboxNotificationCategory,
            target: InboxNotificationTarget,
            title: String,
            body: String,
            occurredAt: Instant,
            dedupKey: String,
            pushRequested: Boolean = false,
            payload: Map<String, String> = emptyMap(),
        ): InboxNotificationDraft {
            require(TYPE_PATTERN.matches(type.code)) { "type code must match $TYPE_PATTERN" }
            require(title.isNotBlank()) { "title must not be blank" }
            require(title.length <= MAX_TITLE_LENGTH) { "title must be at most $MAX_TITLE_LENGTH characters" }
            require(body.length <= MAX_BODY_LENGTH) { "body must be at most $MAX_BODY_LENGTH characters" }
            require(DEDUP_KEY_PATTERN.matches(dedupKey)) { "dedup key must match $DEDUP_KEY_PATTERN" }
            require(payload.size <= MAX_PAYLOAD_ENTRIES) { "payload must have at most $MAX_PAYLOAD_ENTRIES entries" }
            payload.forEach { (key, value) ->
                require(PAYLOAD_KEY_PATTERN.matches(key)) { "payload key must match $PAYLOAD_KEY_PATTERN" }
                require(value.length <= MAX_PAYLOAD_VALUE_LENGTH) {
                    "payload value must be at most $MAX_PAYLOAD_VALUE_LENGTH characters"
                }
                require(value.none { it.isISOControl() }) { "payload value must not contain control characters" }
                require(URL_SCHEME_SEPARATOR !in value) { "payload value must not contain a URL" }
            }
            return InboxNotificationDraft(
                area = type.area,
                type = type.code,
                category = category,
                target = target,
                title = title,
                body = body,
                occurredAt = occurredAt.truncatedTo(ChronoUnit.MICROS),
                dedupKey = dedupKey,
                pushRequested = pushRequested,
                payload = payload.toMap(),
            )
        }
    }
}
