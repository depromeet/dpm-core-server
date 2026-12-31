package core.domain.memberProfile.businessCard.vo

@JvmInline
value class BusinessCardId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
