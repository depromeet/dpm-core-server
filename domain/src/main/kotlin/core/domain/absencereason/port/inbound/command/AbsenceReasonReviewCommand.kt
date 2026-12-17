package core.domain.absencereason.port.inbound.command

import core.domain.absencereason.enums.AbsenceReasonType
import core.domain.attendance.enums.AttendanceStatus
import core.domain.member.vo.MemberId
import core.domain.session.vo.SessionId

/**
 * 운영진의 결석 사유서 검토 요청.
 *
 * @property approved 승인 여부 (true: 승인, false: 반려)
 * @property reasonType 유형을 알 수 없는(자유 입력) 사유서를 승인할 때 운영진이 고른 유형
 * @property expectedAttendanceStatus 운영진이 확인한 승인 후 예상 출석 상태. 값이 있으면 서버가 계산한 결과와 달라졌을 때 거절한다
 * @property allowReReview 승인된 사유서에 버전과 함께 승인을 다시 보내면 결과를 다시 계산할지. 이전 버전 API 는 false 로 같은 결정을 무시한다
 */
data class AbsenceReasonReviewCommand(
    val sessionId: SessionId,
    val memberId: MemberId,
    val approved: Boolean,
    val expectedReviewVersion: String? = null,
    val finalAttendanceStatus: AttendanceStatus? = null,
    val reasonType: AbsenceReasonType? = null,
    val expectedAttendanceStatus: AttendanceStatus? = null,
    val allowReReview: Boolean = true,
)
