package core.domain.memberProfile.socialBadge.vo

@JvmInline
value class SocialBadgeId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
