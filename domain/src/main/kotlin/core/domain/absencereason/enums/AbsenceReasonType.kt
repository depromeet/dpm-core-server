package core.domain.absencereason.enums

/**
 * 19기 출석 규정의 결석 사유 유형. [label] 은 앱 선택지에 표시하고 사유서 내용(contents)으로 저장하는 문자열과 같다.
 *
 * - [Category.EXCUSED]: 승인하면 출석 인정(EXCUSED_ABSENT)
 * - [Category.LATE_ALLOWANCE]: 승인 순서로 같은 기수에서 합산 [LATE_ALLOWANCE_LIMIT] 회까지 지각, 이후 결석
 */
enum class AbsenceReasonType(
    val label: String,
    val category: Category,
) {
    CODING_TEST_JOB("코딩 테스트·취업 활동", Category.LATE_ALLOWANCE),
    BUSINESS_TRIP("회사 출장·워크숍", Category.LATE_ALLOWANCE),
    FAMILY_WEDDING("가족 결혼", Category.EXCUSED),
    FAMILY_FUNERAL("가족 장례", Category.EXCUSED),
    MARRIAGE_MEETING("본인 상견례", Category.EXCUSED),
    ;

    enum class Category {
        EXCUSED,
        LATE_ALLOWANCE,
    }

    companion object {
        /** 회원·기수별 지각 인정 한도 */
        const val LATE_ALLOWANCE_LIMIT = 2

        /** 선택지 문자열과 정확히 같을 때만 분류한다. 자유 입력은 null(운영진이 승인할 때 유형을 정한다). */
        fun fromLabel(contents: String): AbsenceReasonType? = entries.firstOrNull { it.label == contents }
    }
}
