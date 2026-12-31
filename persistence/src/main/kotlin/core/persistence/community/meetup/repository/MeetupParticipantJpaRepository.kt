package core.persistence.community.meetup.repository

import core.entity.community.meetup.MeetupParticipantEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface MeetupParticipantJpaRepository : JpaRepository<MeetupParticipantEntity, Long> {
    fun findByMeetupIdAndCanceledAtIsNullOrderByJoinedAtAscIdAsc(meetupId: Long): List<MeetupParticipantEntity>

    fun findByMeetupIdInAndCanceledAtIsNull(meetupIds: Collection<Long>): List<MeetupParticipantEntity>

    fun findByMeetupIdAndMemberIdAndCanceledAtIsNull(
        meetupId: Long,
        memberId: Long,
    ): MeetupParticipantEntity?

    fun countByMeetupIdAndCanceledAtIsNull(meetupId: Long): Long

    @Query(
        """
        SELECT p.meetupId AS meetupId, COUNT(p.id) AS cnt
        FROM MeetupParticipantEntity p
        WHERE p.meetupId IN :meetupIds AND p.canceledAt IS NULL
        GROUP BY p.meetupId
        """,
    )
    fun countActiveByMeetupIds(
        @Param("meetupIds") meetupIds: Collection<Long>,
    ): List<MeetupParticipantCountRow>

    @Query(
        """
        SELECT DISTINCT p.meetupId FROM MeetupParticipantEntity p
        WHERE p.memberId = :memberId AND p.meetupId IN :meetupIds AND p.canceledAt IS NULL
        """,
    )
    fun findJoinedMeetupIds(
        @Param("memberId") memberId: Long,
        @Param("meetupIds") meetupIds: Collection<Long>,
    ): List<Long>
}

/** [MeetupParticipantJpaRepository.countActiveByMeetupIds] projection. */
interface MeetupParticipantCountRow {
    val meetupId: Long
    val cnt: Long
}
