package core.domain.community.meetup.aggregate

import core.domain.community.meetup.vo.MeetupId
import core.domain.community.meetup.vo.MeetupParticipantId
import core.domain.member.vo.MemberId
import java.time.LocalDateTime

/**
 * 모임 참여자.
 * - 즉시 참여 확정 (승인 없음).
 * - 개설자는 모임 생성과 동시에 participant 1건 자동 생성.
 * - 참여 취소는 soft delete 로 [canceledAt] 세팅. UNIQUE 제약은 (meetup_id, member_id, canceled_at) 로 재참여 가능.
 */
class MeetupParticipant(
    val id: MeetupParticipantId? = null,
    val meetupId: MeetupId,
    val memberId: MemberId,
    val joinedAt: LocalDateTime,
    canceledAt: LocalDateTime? = null,
) {
    var canceledAt: LocalDateTime? = canceledAt
        private set

    fun isActive(): Boolean = canceledAt == null

    /** 본인 취소. 이미 취소된 상태면 재호출해도 변경 없음. */
    fun cancel(at: LocalDateTime) {
        if (canceledAt == null) canceledAt = at
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeetupParticipant) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String =
        "MeetupParticipant(id=$id, meetupId=$meetupId, memberId=$memberId, canceledAt=$canceledAt)"

    companion object {
        /** 신규 참여. [joinedAt] 은 호출자(application)가 결정. */
        fun create(
            meetupId: MeetupId,
            memberId: MemberId,
            joinedAt: LocalDateTime,
        ): MeetupParticipant =
            MeetupParticipant(
                meetupId = meetupId,
                memberId = memberId,
                joinedAt = joinedAt,
            )
    }
}
