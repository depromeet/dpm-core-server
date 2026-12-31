package core.persistence.community.meetup

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.port.outbound.MyMeetupsCount
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import core.persistence.community.meetup.mapper.MeetupEntityMapper
import core.persistence.community.meetup.repository.MeetupJpaRepository
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

@Repository
class MeetupRepository(
    private val jpa: MeetupJpaRepository,
) : MeetupPersistencePort {
    override fun save(meetup: Meetup): Meetup =
        MeetupEntityMapper.toDomain(jpa.save(MeetupEntityMapper.toEntity(meetup)))

    override fun findById(meetupId: MeetupId): Meetup? =
        jpa.findByIdAndDeletedAtIsNull(meetupId.value)?.let { MeetupEntityMapper.toDomain(it) }

    override fun findAllById(meetupIds: Collection<MeetupId>): List<Meetup> {
        if (meetupIds.isEmpty()) return emptyList()
        return jpa.findAllByIdInAndDeletedAtIsNull(meetupIds.map { it.value })
            .map { MeetupEntityMapper.toDomain(it) }
    }

    override fun findByIdForUpdate(meetupId: MeetupId): Meetup? =
        jpa.findByIdAndDeletedAtIsNullForUpdate(meetupId.value)?.let { MeetupEntityMapper.toDomain(it) }

    override fun tryMarkReminderSent(
        meetupId: MeetupId,
        now: LocalDateTime,
    ): Boolean = jpa.markReminderSentIfNull(meetupId.value, now) >= 1

    override fun findActive(
        category: MeetupCategory?,
        activeStatuses: Set<MeetupStatus>,
    ): List<Meetup> =
        jpa.findActive(category?.name, activeStatuses.map { it.name })
            .map { MeetupEntityMapper.toDomain(it) }

    override fun findMyMeetups(
        memberId: MemberId,
        includeHosted: Boolean,
        includeJoined: Boolean,
        statuses: Set<MeetupStatus>,
    ): List<Meetup> {
        if (!includeHosted && !includeJoined) return emptyList()
        if (statuses.isEmpty()) return emptyList()
        return jpa.findMyMeetups(memberId.value, includeHosted, includeJoined, statuses.map { it.name })
            .map { MeetupEntityMapper.toDomain(it) }
    }

    override fun countMyMeetups(
        memberId: MemberId,
        upcomingStatuses: Set<MeetupStatus>,
        pastStatuses: Set<MeetupStatus>,
    ): MyMeetupsCount {
        val upcoming =
            if (upcomingStatuses.isEmpty()) {
                0
            } else {
                jpa.countMyMeetups(memberId.value, upcomingStatuses.map { it.name }).toInt()
            }
        val past =
            if (pastStatuses.isEmpty()) {
                0
            } else {
                jpa.countMyMeetups(memberId.value, pastStatuses.map { it.name }).toInt()
            }
        return MyMeetupsCount(upcomingCount = upcoming, pastCount = past)
    }

    override fun findDueForClose(
        now: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup> {
        if (liveStatuses.isEmpty()) return emptyList()
        return jpa.findDueForClose(now, liveStatuses.map { it.name })
            .map { MeetupEntityMapper.toDomain(it) }
    }

    override fun findDueForReminder(
        from: LocalDateTime,
        to: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup> {
        if (liveStatuses.isEmpty()) return emptyList()
        return jpa.findDueForReminder(from, to, liveStatuses.map { it.name })
            .map { MeetupEntityMapper.toDomain(it) }
    }
}
