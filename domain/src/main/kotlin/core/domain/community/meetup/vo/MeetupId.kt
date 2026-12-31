package core.domain.community.meetup.vo

@JvmInline
value class MeetupId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
