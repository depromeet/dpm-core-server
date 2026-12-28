package core.domain.memberProfile.businessCard.aggregate

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.domain.memberProfile.businessCard.vo.BusinessCardId

/**
 * 회원이 직접 입력하는 명함 내용. 회원당 하나만 가진다(DB UNIQUE(member_id)).
 *
 * 이름·파트·기수·팀은 명함에 저장하지 않는다. 회원 활동 정보에서 조회 시점에 읽어 온다.
 * 소속·소개·관심사는 모두 비어 있을 수 있다(null·빈 리스트). 관심사는 입력한 순서를 유지한다.
 */
class BusinessCard(
    val id: BusinessCardId? = null,
    val memberId: MemberId,
    val affiliationType: BusinessCardAffiliationType?,
    val affiliationName: String?,
    val introduction: String?,
    val interests: List<String>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BusinessCard) return false
        return id == other.id && memberId == other.memberId
    }

    override fun hashCode(): Int = 31 * (id?.hashCode() ?: 0) + memberId.hashCode()

    override fun toString(): String = "BusinessCard(id=$id, memberId=$memberId)"

    companion object {
        /** 소개 최대 글자 수(기획 확정값). 코드포인트 기준으로 센다. */
        const val MAX_INTRODUCTION_LENGTH = 300

        /*
         * 아래 세 값은 기획에서 정한 제한이 아니다. 저장 컬럼 크기와 요청 크기를 지키기 위한 기술적 방어 한도다.
         * 화면 정책(개수·글자 수 제한)이 확정되면 그 값으로 바꾸고 컬럼 크기도 함께 맞춘다.
         */
        const val MAX_AFFILIATION_NAME_LENGTH = 100
        const val MAX_INTEREST_LENGTH = 100
        const val MAX_INTEREST_COUNT = 50

        /**
         * 저장할 명함을 만든다. 값은 호출 전에 정규화·검증이 끝나 있어야 한다.
         * 여기서는 저장 컬럼에 들어갈 수 없는 값만 [IllegalArgumentException] 으로 막는다.
         */
        fun create(
            memberId: MemberId,
            affiliationType: BusinessCardAffiliationType?,
            affiliationName: String?,
            introduction: String?,
            interests: List<String>,
        ): BusinessCard {
            require(affiliationName == null || affiliationType != null) { "affiliationName requires affiliationType" }
            require(affiliationName == null || affiliationName.isNotBlank()) { "affiliationName must not be blank" }
            require(codePoints(affiliationName) <= MAX_AFFILIATION_NAME_LENGTH) { "affiliationName is too long" }
            require(introduction == null || introduction.isNotBlank()) { "introduction must not be blank" }
            require(codePoints(introduction) <= MAX_INTRODUCTION_LENGTH) { "introduction is too long" }
            require(interests.size <= MAX_INTEREST_COUNT) { "too many interests" }
            require(interests.all { it.isNotBlank() && codePoints(it) <= MAX_INTEREST_LENGTH }) { "invalid interest" }
            require(interests.distinct().size == interests.size) { "duplicate interest" }
            return BusinessCard(
                memberId = memberId,
                affiliationType = affiliationType,
                affiliationName = affiliationName,
                introduction = introduction,
                interests = interests,
            )
        }

        /** VARCHAR(n) 은 코드포인트 기준이라 UTF-16 길이가 아니라 코드포인트로 센다(이모지 대응). */
        fun codePoints(value: String?): Int = value?.let { it.codePointCount(0, it.length) } ?: 0
    }
}
