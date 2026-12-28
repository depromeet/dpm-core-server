package core.domain.notification.event

import core.domain.absencereason.enums.AbsenceReasonReviewOutcome
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId

/**
 * 심사 결과가 실제로 바뀌었을 때 커밋 후 제출자에게 알리기 위한 이벤트.
 *
 * @property outcome 승인 결과. null 이면 반려(승인 취소 포함)다.
 */
data class AbsenceReasonReviewedEvent(
    val sessionId: SessionId,
    val memberId: MemberId,
    val week: Int,
    val outcome: AbsenceReasonReviewOutcome?,
) {
    val approved: Boolean
        get() = outcome != null
}
