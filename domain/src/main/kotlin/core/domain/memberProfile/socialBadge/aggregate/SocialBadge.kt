package core.domain.memberProfile.socialBadge.aggregate

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.domain.memberProfile.socialBadge.vo.SocialBadgeId

/**
 * 멤버가 명함에 노출하는 소셜 링크 하나. 같은 멤버는 타입당 하나만 가질 수 있다(DB UNIQUE(member_id, type)).
 * URL 형식은 서버에서 검증하지 않는다(공백·빈 문자열·2048자 초과만 거른다).
 */
class SocialBadge(
    val id: SocialBadgeId? = null,
    val memberId: MemberId,
    val type: SocialBadgeType,
    val url: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SocialBadge) return false
        return id == other.id && memberId == other.memberId && type == other.type
    }

    override fun hashCode(): Int {
        var result = id?.hashCode() ?: 0
        result = 31 * result + memberId.hashCode()
        result = 31 * result + type.hashCode()
        return result
    }

    override fun toString(): String = "SocialBadge(id=$id, memberId=$memberId, type=$type)"

    companion object {
        const val MAX_URL_LENGTH = 2048

        /**
         * 새 소셜뱃지를 만든다. url 이 공백이거나 비어 있거나 2048자를 넘으면 [IllegalArgumentException] 을 던진다.
         * 애플리케이션 레이어에서 이 예외를 잡아 SOCIAL_BADGE-400-01 로 변환한다.
         */
        fun create(
            memberId: MemberId,
            type: SocialBadgeType,
            url: String,
        ): SocialBadge {
            require(url.isNotBlank()) { "url must not be blank" }
            require(url.length <= MAX_URL_LENGTH) { "url must be at most $MAX_URL_LENGTH characters" }
            return SocialBadge(
                memberId = memberId,
                type = type,
                url = url,
            )
        }
    }
}
