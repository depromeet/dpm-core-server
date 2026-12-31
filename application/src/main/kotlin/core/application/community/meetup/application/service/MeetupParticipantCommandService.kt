package core.application.community.meetup.application.service

import core.application.community.meetup.application.exception.MeetupAlreadyJoinedException
import core.application.community.meetup.application.exception.MeetupCapacityFullException
import core.application.community.meetup.application.exception.MeetupHostCannotSelfCancelException
import core.application.community.meetup.application.exception.MeetupNotFoundException
import core.application.community.meetup.application.exception.MeetupNotJoinableException
import core.application.community.meetup.application.exception.MeetupParticipantNotFoundException
import core.application.community.meetup.application.notification.MeetupNotificationDispatcher
import core.application.community.meetup.presentation.response.MeetupJoinedResponse
import core.domain.community.meetup.aggregate.Meetup
import core.domain.community.meetup.aggregate.MeetupParticipant
import core.domain.community.meetup.port.outbound.MeetupParticipantPersistencePort
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * 참여/취소 서비스.
 *
 * - 승인 없이 즉시 참여 확정.
 * - 정원 마감(FULL) · 종료(CLOSED) · 취소(CANCELED) 모임 참여는 모두 409.
 * - 동시 참여 경쟁: 비관적 락(findByIdForUpdate)으로 meetup 레코드를 X-lock 걸어 phantom read 방지.
 *   추가로 DB UNIQUE 제약 + DataIntegrityViolation 포획으로 동일 멤버 중복 insert 를 차단한다.
 * - 재참여 허용: canceled_at IS NULL 부분 유니크로 이전 취소 이력이 있어도 신규 참여 가능.
 * - 알림(첫 참여, 참여자 취소)은 이벤트로 발행되고 커밋 후 리스너가 발송한다.
 */
@Service
@Transactional
class MeetupParticipantCommandService(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val participantPersistencePort: MeetupParticipantPersistencePort,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val notificationDispatcher: MeetupNotificationDispatcher,
    private val clock: Clock,
) {
    /** 참여. */
    fun join(
        meetupId: MeetupId,
        memberId: MemberId,
    ): MeetupJoinedResponse {
        // 비관적 락 — countActive → insert 사이 phantom read 를 막는다.
        val meetup = loadMeetupForUpdate(meetupId)
        validateJoinable(meetup, memberId)

        val currentCount = participantPersistencePort.countActive(meetupId)
        if (currentCount >= meetup.capacity) throw MeetupCapacityFullException()

        val now = now()
        try {
            participantPersistencePort.save(
                MeetupParticipant.create(
                    meetupId = meetupId,
                    memberId = memberId,
                    joinedAt = now,
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            // UNIQUE 충돌 — 동시에 이미 참여 insert 가 완료됐을 가능성
            throw MeetupAlreadyJoinedException()
        }

        // 참여 후 수 다시 계산(동시성 보정)
        val newCount = participantPersistencePort.countActive(meetupId)
        meetup.recomputeCapacityStatus(newCount)
        val openChatRegistered = meetup.openChatRegisteredAt != null

        // 첫 참여(개설자 외) & 중복 방지 플래그 미설정이면 알림 발송 대상
        val shouldNotifyFirstJoin = meetup.shouldNotifyFirstJoin() && newCount >= 2 // 개설자 1 + 신규 1
        if (shouldNotifyFirstJoin) {
            meetup.markFirstJoinNotified(now)
        }

        val saved = meetupPersistencePort.save(meetup)
        if (shouldNotifyFirstJoin) {
            notificationDispatcher.notifyFirstJoin(saved, openChatRegistered)
        }

        return MeetupJoinedResponse(
            meetupId = meetupId.value,
            participantCount = newCount,
            capacity = saved.capacity,
            openChatRegistered = openChatRegistered,
        )
    }

    /** 내 참여 취소. 개설자는 사용 불가(409). */
    fun leave(
        meetupId: MeetupId,
        memberId: MemberId,
    ) {
        val meetup = loadMeetup(meetupId)
        if (meetup.isHost(memberId)) throw MeetupHostCannotSelfCancelException()

        val participant =
            participantPersistencePort.findActiveByMeetupIdAndMemberId(meetupId, memberId)
                ?: throw MeetupParticipantNotFoundException()

        participant.cancel(at = now())
        participantPersistencePort.save(participant)

        val newCount = participantPersistencePort.countActive(meetupId)
        meetup.recomputeCapacityStatus(newCount)
        val saved = meetupPersistencePort.save(meetup)

        val cancelerName = memberQueryUseCase.getMemberById(memberId).name
        notificationDispatcher.notifyParticipantCanceled(saved, cancelerName, newCount)
    }

    private fun loadMeetup(meetupId: MeetupId): Meetup =
        meetupPersistencePort.findById(meetupId) ?: throw MeetupNotFoundException()

    private fun loadMeetupForUpdate(meetupId: MeetupId): Meetup =
        meetupPersistencePort.findByIdForUpdate(meetupId) ?: throw MeetupNotFoundException()

    private fun validateJoinable(
        meetup: Meetup,
        memberId: MemberId,
    ) {
        if (meetup.status.isTerminated()) throw MeetupNotJoinableException()
        val meetupId = meetup.id ?: throw IllegalStateException("저장된 모임 id 가 null 일 수 없습니다")
        if (participantPersistencePort.findActiveByMeetupIdAndMemberId(meetupId, memberId) != null) {
            throw MeetupAlreadyJoinedException()
        }
    }

    private fun now(): LocalDateTime = LocalDateTime.now(clock)
}
