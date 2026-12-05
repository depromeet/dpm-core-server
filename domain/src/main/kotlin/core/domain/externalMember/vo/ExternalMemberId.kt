package core.domain.externalMember.vo

@JvmInline
value class ExternalMemberId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
