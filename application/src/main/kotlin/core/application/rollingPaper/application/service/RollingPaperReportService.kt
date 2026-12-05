package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperReport
import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperReportConflictException
import core.domain.rollingPaper.port.outbound.RollingPaperReportPersistencePort
import core.domain.rollingPaper.vo.RollingPaperId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 롤링페이퍼 신고(07-3). "내가 내용을 볼 수 있는 롤페" 중 "내가 쓴 글이 아닌 것"만 신고할 수 있다.
 *
 * 처리 순서(중요): 사유 형식 검증 → 롤페 조회(deletedAt 제외) → 내 참여자 find(없을 수 있음) →
 * 볼 수 있는지([core.domain.rollingPaper.aggregate.RollingPaper.isContentVisibleTo])·본인 글 체크 →
 * 통과하면 참여자 getOrCreate → 저장.
 * - 거절되는 요청 때문에 참여자 행이 먼저 생기지 않도록 getOrCreate 는 모든 검증 뒤에 둔다.
 * - 볼 수 없음(남의 PRIVATE)·없음·삭제는 전부 404 로 숨긴다. 본인 글은 403, 중복은 409.
 * - 1차에서는 회원 토큰만 처리한다(외부인은 #789 에서 resolver 가 바뀌면 붙는다).
 */
@Service
@Transactional
class RollingPaperReportService(
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val rollingPaperReportPersistencePort: RollingPaperReportPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
) {
    fun report(
        memberId: MemberId,
        rollingPaperId: Long,
        reason: RollingPaperReportReason,
        detail: String?,
    ) {
        validateReason(reason, detail)

        val paper =
            rollingPaperPersistencePort.findByIdOrNull(rollingPaperId)
                ?: throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)

        // 내 참여자 행이 없을 수 있다(04 를 구경만 한 디퍼 등). viewerId=null 이면 제3자로 보고 PUBLIC 만 볼 수 있다.
        val myParticipant = currentMemberResolver.find(memberId)
        if (!paper.isContentVisibleTo(myParticipant?.id)) {
            throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)
        }
        // isContentVisibleTo 는 보낸 사람도 true 라서 본인 글은 따로 막는다(403, FE 는 신고 버튼을 숨긴다).
        if (myParticipant != null && paper.senderId == myParticipant.id) {
            throw BusinessException(RollingPaperExceptionCode.REPORT_OWN_NOT_ALLOWED)
        }

        // 검증을 모두 통과한 뒤에만 참여자 행을 확보한다(거절 요청이 행을 만들지 않도록).
        val reporter = currentMemberResolver.getOrCreate(memberId)

        try {
            rollingPaperReportPersistencePort.save(
                RollingPaperReport.create(
                    rollingPaperId = RollingPaperId(rollingPaperId),
                    reporterId = requireNotNull(reporter.id),
                    reason = reason,
                    detail = detail,
                ),
            )
        } catch (_: RollingPaperReportConflictException) {
            throw BusinessException(RollingPaperExceptionCode.ALREADY_REPORTED)
        }
    }

    private fun validateReason(
        reason: RollingPaperReportReason,
        detail: String?,
    ) {
        if (!reason.requiresDetail) return
        val trimmed = detail?.trim()
        if (trimmed.isNullOrEmpty() || trimmed.length > RollingPaperReport.MAX_DETAIL_LENGTH) {
            throw BusinessException(RollingPaperExceptionCode.REPORT_REASON_INVALID)
        }
    }
}
