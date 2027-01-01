package core.domain.memberProfile.businessCard.enums

/**
 * 명함에 적는 소속 구분. 화면에서 고를 수 있는 값은 재직·재학 두 가지뿐이다.
 */
enum class BusinessCardAffiliationType {
    /** 재직 — 소속명은 회사명 */
    EMPLOYED,

    /** 재학 — 소속명은 학교명 */
    ENROLLED,
}
