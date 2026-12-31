package core.domain.notification.inbox.vo

@JvmInline
value class InboxNotificationId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
