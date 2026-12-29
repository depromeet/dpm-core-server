package core.domain.coffeeChat.request.vo

@JvmInline
value class CoffeeChatRequestId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
