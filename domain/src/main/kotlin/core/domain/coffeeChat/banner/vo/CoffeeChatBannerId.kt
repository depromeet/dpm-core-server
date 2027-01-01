package core.domain.coffeeChat.banner.vo

@JvmInline
value class CoffeeChatBannerId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
