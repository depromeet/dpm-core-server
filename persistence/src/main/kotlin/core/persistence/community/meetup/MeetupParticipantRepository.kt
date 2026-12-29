package core.persistence.community.meetup

import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import core.persistence.community.meetup.mapper.MeetupEntityMapper
import core.persistence.community.meetup.repository.MeetupParticipantJpaRepository
import org.springframework.stereotype.Repository

@Repository
class MeetupParticipantRepository(
    private val jpa: MeetupParticipantJpaRepository,
) : MeetupParticipantPersistencePort {
    override fun save(participant: MeetupParticipant): MeetupParticipant =
        MeetupEntityMapper.toDomain(jpa.save(MeetupEntityMapper.toEntity(participant)))

    override fun findActiveByMeetupId(meetupId: MeetupId): List<MeetupParticipant> =
        jpa.findByMeetupIdAndCanceledAtIsNullOrderByJoinedAtAscIdAsc(meetupId.value)
            .map { MeetupEntityMapper.toDomain(it) }

    override fun findActiveByMeetupIds(meetupIds: Collection<MeetupId>): List<MeetupParticipant> {
        if (meetupIds.isEmpty()) return emptyList()
        return jpa.findByMeetupIdInAndCanceledAtIsNull(meetupIds.map { it.value })
            .map { MeetupEntityMapper.toDomain(it) }
    }

    override fun findActiveByMeetupIdAndMemberId(
        meetupId: MeetupId,
        memberId: MemberId,
    ): MeetupParticipant? =
        jpa.findByMeetupIdAndMemberIdAndCanceledAtIsNull(meetupId.value, memberId.value)
            ?.let { MeetupEntityMapper.toDomain(it) }

    override fun countActive(meetupId: MeetupId): Int = jpa.countByMeetupIdAndCanceledAtIsNull(meetupId.value).toInt()

    override fun countActiveByMeetupIds(meetupIds: Collection<MeetupId>): Map<MeetupId, Int> {
        if (meetupIds.isEmpty()) return emptyMap()
        val rows = jpa.countActiveByMeetupIds(meetupIds.map { it.value })
        val byId = rows.associate { MeetupId(it.meetupId) to it.cnt.toInt() }
        return meetupIds.associateWith { byId[it] ?: 0 }
    }

    override fun findJoinedMeetupIds(
        memberId: MemberId,
        meetupIds: Collection<MeetupId>,
    ): Set<MeetupId> {
        if (meetupIds.isEmpty()) return emptySet()
        return jpa.findJoinedMeetupIds(memberId.value, meetupIds.map { it.value })
            .map { MeetupId(it) }
            .toSet()
    }
}
