package core.domain.community.meetup.enums

/**
 * 모임 상태 전이:
 * OPEN → FULL(정원 마감) · CLOSED(종료) · CANCELED(개설자 전체 취소)
 * - OPEN      : 모집 중, 신규 참여 가능
 * - FULL      : 정원 마감. 조회 가능, 참여 불가. 참여자 취소로 자리 생기면 OPEN 복귀 가능
 * - CLOSED    : 모임 시간 종료 (지난 모임 탭에만 노출)
 * - CANCELED  : 개설자 전체 취소 (영구, 재참여 불가, 링크 비공개)
 */
enum class MeetupStatus {
    OPEN,
    FULL,
    CLOSED,
    CANCELED,
    ;

    fun isJoinable(): Boolean = this == OPEN

    fun isTerminated(): Boolean = this == CLOSED || this == CANCELED
}
