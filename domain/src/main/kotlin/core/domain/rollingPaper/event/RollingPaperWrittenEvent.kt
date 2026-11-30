package core.domain.rollingPaper.event

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId

/**
 * 롤링페이퍼가 작성됐다는 도메인 사실 이벤트.
 * 알림 전용이 아니라 롤페 도메인의 사실이며, 도착 푸시(#771)·격려 푸시(#773) 등 여러 리스너가 듣는다.
 */
data class RollingPaperWrittenEvent(
    val rollingPaperId: Long,
    val cohortId: CohortId,
    val senderId: MemberId,
    val receiverId: MemberId,
    val senderName: String,
    val isReply: Boolean,
)
