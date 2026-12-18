package core.domain.memberProfile.socialBadge.enums

/**
 * 멤버가 명함에 노출할 수 있는 링크 종류.
 * 응답 정렬은 선언 순서를 사용한다(GITHUB → LINKEDIN → BEHANCE → INSTAGRAM → NOTION → GENERAL).
 *
 * GENERAL 은 타입이 지정되지 않은 일반 링크로, 같은 멤버가 여러 개 등록할 수 있다.
 * 나머지 타입은 멤버당 1개로 제한된다.
 */
enum class SocialBadgeType {
    GITHUB,
    LINKEDIN,
    BEHANCE,
    INSTAGRAM,
    NOTION,
    GENERAL,
}
