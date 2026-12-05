package core.domain.rollingPaper.enums

/**
 * 롤링페이퍼 신고 사유(피그마 07-3 확정, 5종).
 *
 * [ETC] 만 직접 입력([requiresDetail])이 필요하다. 나머지 사유는 detail 을 저장하지 않는다(null).
 * requiresDetail 규칙은 [core.domain.sessionFeedback.enums.SessionFeedbackAspect] 의 ETC 패턴을 따른다.
 */
enum class RollingPaperReportReason(
    val requiresDetail: Boolean = false,
) {
    ABUSE,
    SEXUAL,
    SPAM,
    PRIVACY,
    ETC(requiresDetail = true),
}
