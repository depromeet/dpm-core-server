package core.domain.notification.push.vo

@JvmInline
value class InboxPushDeliveryId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
