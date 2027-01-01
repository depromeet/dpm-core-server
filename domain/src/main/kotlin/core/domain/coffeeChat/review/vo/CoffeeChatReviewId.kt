package core.domain.coffeeChat.review.vo

@JvmInline
value class CoffeeChatReviewId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
