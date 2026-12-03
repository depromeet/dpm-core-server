package core.domain.rollingPaper.port.inbound.command

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId

/**
 * 롤링페이퍼 작성 명령.
 * [senderId]·[receiverId] 는 참여자 id, [cohortId] 는 작성 시점 활성 기수,
 * [requestKey] 는 클라이언트가 작성 화면마다 발급하는 UUID(중복 전송 방지용),
 * [replyToId] 는 '이어서 답장하기'로 쓸 때 원본 글 id(아니면 null).
 */
data class RollingPaperWriteCommand(
    val senderId: RollingPaperMemberId,
    val receiverId: RollingPaperMemberId,
    val cohortId: CohortId,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val content: String,
    val requestKey: String,
    val replyToId: RollingPaperId? = null,
)
