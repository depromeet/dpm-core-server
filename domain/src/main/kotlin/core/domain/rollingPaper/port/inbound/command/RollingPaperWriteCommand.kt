package core.domain.rollingPaper.port.inbound.command

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility

/**
 * 롤링페이퍼 작성 명령.
 * [cohortId] 는 작성 시점 활성 기수, [requestKey] 는 클라이언트가 작성 화면마다 발급하는 UUID(중복 전송 방지용).
 */
data class RollingPaperWriteCommand(
    val senderId: MemberId,
    val receiverId: MemberId,
    val cohortId: CohortId,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val content: String,
    val requestKey: String,
)
