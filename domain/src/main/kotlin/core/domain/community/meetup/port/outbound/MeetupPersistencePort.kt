package core.domain.community.meetup.port.outbound

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId

/**
 * 모임 영속성 포트.
 * 모든 조회는 삭제되지 않은 모임(`deletedAt IS NULL`)만 다룬다.
 */
interface MeetupPersistencePort {
    fun save(meetup: Meetup): Meetup

    fun findById(meetupId: MeetupId): Meetup?

    /** 삭제되지 않은 모임을 id 집합으로 일괄 조회. 알림함 상태 해소용 1회 쿼리. */
    fun findAllById(meetupIds: Collection<MeetupId>): List<Meetup>

    /**
     * 메인 목록. 카테고리 필터 optional.
     * 반환 조건: deletedAt IS NULL AND status IN ([activeStatuses]). 정렬: meetAt ASC.
     */
    fun findActive(
        category: MeetupCategory?,
        activeStatuses: Set<MeetupStatus>,
    ): List<Meetup>

    /** 내가 개설했거나 참여 중인 모임을 상태 집합으로 필터해 반환. 정렬 meetAt ASC. */
    fun findMyMeetups(
        memberId: MemberId,
        includeHosted: Boolean,
        includeJoined: Boolean,
        statuses: Set<MeetupStatus>,
    ): List<Meetup>

    /** 내 모임 요약 카운트. `(upcomingCount, pastCount)`. */
    fun countMyMeetups(
        memberId: MemberId,
        upcomingStatuses: Set<MeetupStatus>,
        pastStatuses: Set<MeetupStatus>,
    ): MyMeetupsCount
}

/** [MeetupPersistencePort.countMyMeetups] 결과. */
data class MyMeetupsCount(
    val upcomingCount: Int,
    val pastCount: Int,
)
