package core.domain.absencereason.port.inbound.command

import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId

/**
 * @property imageIds null 이면 기존 첨부 유지, 값이 있으면 그 순서로 교체.
 * 저장 결과에 증빙이 한 장 이상 남아야 하므로 새 사유서의 null 과 빈 목록은 거절한다.
 */
data class AbsenceReportCreateCommand(
    val sessionId: SessionId,
    val memberId: MemberId,
    val contents: String,
    val imageIds: List<ImageId>? = null,
)
