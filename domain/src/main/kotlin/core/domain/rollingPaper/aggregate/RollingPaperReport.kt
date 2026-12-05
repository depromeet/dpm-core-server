package core.domain.rollingPaper.aggregate

import core.domain.rollingPaper.enums.RollingPaperReportReason
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperReportId
import java.time.Instant

/**
 * 롤링페이퍼 신고 한 건.
 *
 * - [reporterId] 는 신고한 사람의 **참여자 id**([RollingPaperMemberId])다(롤페의 sender_id/receiver_id 와 같은 기준).
 * - 같은 롤페를 같은 참여자가 두 번 신고할 수 없다(UNIQUE(rolling_paper_id, reporter_id) → 409 로 끝낸다).
 * - [detail] 은 사유가 [RollingPaperReportReason.requiresDetail] 일 때만 값이 있고, 아니면 null 이다([create] 에서 정규화).
 * - 운영진 알림/조치는 없다. 저장만 하고 조치는 이후 어드민에서 한다.
 */
class RollingPaperReport(
    val id: RollingPaperReportId? = null,
    val rollingPaperId: RollingPaperId,
    val reporterId: RollingPaperMemberId,
    val reason: RollingPaperReportReason,
    val detail: String? = null,
    createdAt: Instant? = null,
) {
    var createdAt: Instant? = createdAt
        private set

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RollingPaperReport) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String =
        "RollingPaperReport(id=$id, rollingPaperId=$rollingPaperId, reporterId=$reporterId, reason=$reason)"

    companion object {
        /** 직접 입력 사유([RollingPaperReportReason.ETC]) 최대 길이(코드포인트 기준). DB 컬럼과 묶여 있어 도메인 상수로 둔다. */
        const val MAX_DETAIL_LENGTH = 100

        /**
         * 신고 생성. 사유가 직접 입력이면 [detail] 을 trim 해 담고(비공백·[MAX_DETAIL_LENGTH] 이내), 아니면 detail 은 null 로 버린다.
         * 사용자 대상 형식 검증(400)은 서비스에서 먼저 하고, 여기 require 는 불변 보장용 안전망이다.
         */
        fun create(
            rollingPaperId: RollingPaperId,
            reporterId: RollingPaperMemberId,
            reason: RollingPaperReportReason,
            detail: String?,
        ): RollingPaperReport {
            val normalizedDetail =
                if (reason.requiresDetail) {
                    val trimmed = detail?.trim()
                    require(!trimmed.isNullOrEmpty()) { "직접 입력 사유에는 내용이 필요합니다" }
                    require(trimmed.length <= MAX_DETAIL_LENGTH) { "직접 입력 사유는 ${MAX_DETAIL_LENGTH}자 이내여야 합니다" }
                    trimmed
                } else {
                    null
                }
            return RollingPaperReport(
                rollingPaperId = rollingPaperId,
                reporterId = reporterId,
                reason = reason,
                detail = normalizedDetail,
                createdAt = Instant.now(),
            )
        }
    }
}
