package core.domain.rollingPaper.enums

/** 롤페와 함께 초대장 보내기 — 링크 미리보기 상태(#832). 받는 사람·보낸 사람 화면 분기에 쓴다. */
enum class RollingPaperGiftState {
    /** 받을 수 있음 */
    CLAIMABLE,

    /** 내가 보낸 링크(본인은 받을 수 없음) */
    MINE,

    /** 내가 이미 받음 */
    CLAIMED_BY_ME,

    /** 다른 사람이 이미 받음 */
    CLAIMED_BY_OTHER,

    /** 이벤트 종료 */
    EVENT_CLOSED,
}
