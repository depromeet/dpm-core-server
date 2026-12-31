package core.domain.notification.push.vo

import java.time.Instant

/**
 * 공급자에 보낼 메시지 한 건.
 *
 * @property expiresAt 공급자가 이 시각 이후에는 단말에 전달하지 않도록 함께 넘기는 만료 시각
 */
class InboxPushMessage(
    val token: String,
    val title: String,
    val body: String,
    val data: Map<String, Any>,
    val expiresAt: Instant,
) {
    /** 토큰 원문과 문구가 로그에 찍히지 않도록 내용을 드러내지 않는다. */
    override fun toString(): String = "InboxPushMessage(token=***, expiresAt=$expiresAt)"
}
