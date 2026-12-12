package core.domain.rollingPaper.enums

/** 롤링페이퍼 이벤트 진행 상태. 홈 배너·작성 버튼 노출 판단에 쓴다. */
enum class RollingPaperEventStatus {
    /** 시작 전 */
    BEFORE,

    /** 진행 중(작성 가능) */
    OPEN,

    /** 종료 */
    CLOSED,
}
