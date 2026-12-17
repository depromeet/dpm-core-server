package core.domain.memberProfile.socialBadge.enums

/**
 * 멤버가 명함에 노출할 수 있는 소셜 링크 종류.
 * 응답 정렬은 선언 순서를 사용한다(GITHUB → LINKEDIN → BEHANCE → BLOG → NOTION).
 */
enum class SocialBadgeType {
    GITHUB,
    LINKEDIN,
    BEHANCE,
    BLOG,
    NOTION,
}
