package core.domain.community.meetup.port.outbound

import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId

/**
 * 모임 참여자 영속성 포트.
 * 활성 참여자(`canceled_at IS NULL`) 기준의 조회·카운트와 참여 이력(개인 과거 참여 포함) 조회를 분리한다.
 */
interface MeetupParticipantPersistencePort {
    fun save(participant: MeetupParticipant): MeetupParticipant

    /** 특정 모임의 활성 참여자 전원. 정렬 joined_at ASC(개설자 먼저). */
    fun findActiveByMeetupId(meetupId: MeetupId): List<MeetupParticipant>

    fun findActiveByMeetupIds(meetupIds: Collection<MeetupId>): List<MeetupParticipant>

    /** 특정 모임에서 지정 멤버의 **활성** 참여 레코드. */
    fun findActiveByMeetupIdAndMemberId(
        meetupId: MeetupId,
        memberId: MemberId,
    ): MeetupParticipant?

    /** 활성 참여자 수(단수 participantCount). */
    fun countActive(meetupId: MeetupId): Int

    /** 여러 모임의 활성 참여자 수 batch 조회. key=meetupId. value=count. 참여자 없는 모임도 0 으로 포함. */
    fun countActiveByMeetupIds(meetupIds: Collection<MeetupId>): Map<MeetupId, Int>

    /** 멤버가 활성 참여 중인 모임 id 집합. (목록/상세 응답의 `isJoined` 계산용) */
    fun findJoinedMeetupIds(
        memberId: MemberId,
        meetupIds: Collection<MeetupId>,
    ): Set<MeetupId>
}
