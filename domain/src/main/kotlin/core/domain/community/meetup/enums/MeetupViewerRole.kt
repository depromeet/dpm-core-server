package core.domain.community.meetup.enums

/**
 * 모임 상세 조회 시 "요청자의 모임 내 역할".
 * - HOST        : 개설자
 * - PARTICIPANT : 참여 중
 * - GUEST       : 비참여자 (로그인은 했으나 참여하지 않음)
 */
enum class MeetupViewerRole {
    HOST,
    PARTICIPANT,
    GUEST,
}
