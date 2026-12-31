package core.domain.community.meetup.port.outbound

import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.enums.MeetupCategory
import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import java.time.LocalDateTime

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
     * 비관적 락으로 meetup 레코드를 X-lock.
     * 참여 정원 체크·갱신 경로에서 사용 (레이스 컨디션 방지).
     * 반드시 활성(@Transactional) 트랜잭션 안에서 호출해야 락이 유효하다.
     */
    fun findByIdForUpdate(meetupId: MeetupId): Meetup?

    /**
     * 리마인더 발송 플래그를 조건부로 세팅한다.
     * UPDATE ... SET reminder_sent_at = :now WHERE id = :id AND reminder_sent_at IS NULL 수행 후,
     * 영향 행 수가 1 인 경우에만 true 반환. 다중 노드 스케줄러의 중복 발송을 방지한다.
     */
    fun tryMarkReminderSent(
        meetupId: MeetupId,
        now: LocalDateTime,
    ): Boolean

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

    /**
     * 스케줄러 — meetAt 이 [now] 이하이면서 OPEN/FULL 상태인 모임.
     * CLOSED 전환용.
     */
    fun findDueForClose(
        now: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup>

    /**
     * 스케줄러 — meetAt 이 [from, to] 사이이고 OPEN/FULL 이며
     * reminder_sent_at 이 NULL 인 모임. 시작 1시간 전 리마인드 발송 후보.
     * from/to 범위는 "1시간 전" 의미를 반영해 호출자가 좁게 지정한다.
     */
    fun findDueForReminder(
        from: LocalDateTime,
        to: LocalDateTime,
        liveStatuses: Set<MeetupStatus>,
    ): List<Meetup>
}

/** [MeetupPersistencePort.countMyMeetups] 결과. */
data class MyMeetupsCount(
    val upcomingCount: Int,
    val pastCount: Int,
)
