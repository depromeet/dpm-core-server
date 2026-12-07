package core.domain.externalMember.aggregate

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider
import java.time.Instant

/**
 * 롤링페이퍼 외부인(디프만 회원이 아닌 사람).
 *
 * 초대링크로 들어와 소셜 로그인한 사람을 `members` 와 분리해 저장한다.
 * `member_oauth` 와 같은 (provider, externalId) 로 같은 소셜 계정을 식별한다.
 * 롤페에서는 [RollingPaperMember] 를 통해 참여자로 연결된다.
 */
class ExternalMember(
    val id: ExternalMemberId? = null,
    val provider: OAuthProvider,
    val externalId: String,
    val name: String,
    val email: String? = null,
    createdAt: Instant? = null,
    updatedAt: Instant? = null,
    deletedAt: Instant? = null,
) {
    var createdAt: Instant? = createdAt
        private set

    var updatedAt: Instant? = updatedAt
        private set

    var deletedAt: Instant? = deletedAt
        private set

    fun delete() {
        deletedAt = Instant.now()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExternalMember) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String = "ExternalMember(id=$id, provider=$provider, name='$name')"

    companion object {
        /** 소셜 로그인으로 처음 들어온 외부인 생성. [email] 은 미동의 시 null. */
        fun of(
            provider: OAuthProvider,
            externalId: String,
            name: String,
            email: String? = null,
        ): ExternalMember =
            ExternalMember(
                provider = provider,
                externalId = externalId,
                name = name,
                email = email?.takeIf { it.isNotBlank() },
                createdAt = Instant.now(),
            )
    }
}
