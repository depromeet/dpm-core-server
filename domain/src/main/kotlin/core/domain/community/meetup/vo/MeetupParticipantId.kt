package core.domain.community.meetup.vo

@JvmInline
value class MeetupParticipantId(
    val value: Long,
) {
    override fun toString(): String = value.toString()
}
