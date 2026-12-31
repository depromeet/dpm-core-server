package core.domain.community.meetup.enums

/**
 * 모임 카테고리(4종).
 * - CAREER        : 커리어·직무
 * - STUDY_WORK    : 스터디·작업
 * - FOOD_SOCIAL   : 식사·친목
 * - SPORTS_HOBBY  : 운동·취미
 *
 * 응답 DTO 에는 enum `.name` 문자열을 그대로 노출한다.
 */
enum class MeetupCategory {
    CAREER,
    STUDY_WORK,
    FOOD_SOCIAL,
    SPORTS_HOBBY,
    ;

    companion object {
        /** Request DTO 에서 문자열로 들어온 값을 안전하게 매핑한다. 잘못된 값이면 null. */
        fun fromOrNull(value: String?): MeetupCategory? = value?.let { entries.firstOrNull { it.name == value } }
    }
}
