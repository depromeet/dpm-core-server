package core.domain.rollingPaper.aggregate

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.vo.RollingPaperMemberId
import java.time.Instant

/**
 * 롤링페이퍼 참여자(회원 또는 외부인) — 1인 1행.
 *
 * 롤페는 회원 id 가 아니라 이 참여자 id([RollingPaperMemberId])를 가리킨다.
 * - 디프만 회원이면 [memberId], 외부인이면 [externalMemberId] 중 **정확히 하나만** 값이 있다(init 검증).
 *   (통합 테스트 스키마에는 CHECK 가 없을 수 있어 도메인에서 항상 보장한다.)
 * - 디퍼 여부는 저장하지 않는다. [memberId] 가 있어도 디퍼가 아닐 수 있고(PENDING·OB 등),
 *   디퍼 판단은 애플리케이션이 매 요청 isRecipient 로 계산한다.
 * - [inviteSlug] 는 초대링크용 랜덤 값으로 행과 함께 항상 생성한다(소문자+숫자).
 */
class RollingPaperMember(
    val id: RollingPaperMemberId? = null,
    val memberId: MemberId? = null,
    val externalMemberId: ExternalMemberId? = null,
    val inviteSlug: String,
    createdAt: Instant? = null,
    updatedAt: Instant? = null,
) {
    var createdAt: Instant? = createdAt
        private set

    var updatedAt: Instant? = updatedAt
        private set

    init {
        require((memberId != null) != (externalMemberId != null)) {
            "참여자는 회원·외부인 중 정확히 하나여야 합니다. memberId=$memberId, externalMemberId=$externalMemberId"
        }
        require(INVITE_SLUG_FORMAT.matches(inviteSlug)) {
            "inviteSlug 는 소문자+숫자 ${InviteSlugGenerator.LENGTH}자여야 합니다: $inviteSlug"
        }
    }

    /** 디프만 회원 참여자 여부(=디퍼 여부 아님. 회원 id 유무일 뿐). */
    val isMember: Boolean
        get() = memberId != null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RollingPaperMember) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String =
        "RollingPaperMember(id=$id, memberId=$memberId, externalMemberId=$externalMemberId)"

    companion object {
        /** 초대 slug 형식: 소문자+숫자 고정 길이([InviteSlugGenerator] 출력과 일치). */
        private val INVITE_SLUG_FORMAT = Regex("^[a-z0-9]{${InviteSlugGenerator.LENGTH}}$")

        /** 디프만 회원 참여자 생성. */
        fun ofMember(
            memberId: MemberId,
            inviteSlug: String,
        ): RollingPaperMember =
            RollingPaperMember(
                memberId = memberId,
                inviteSlug = inviteSlug,
                createdAt = Instant.now(),
            )

        /** 외부인 참여자 생성. */
        fun ofExternal(
            externalMemberId: ExternalMemberId,
            inviteSlug: String,
        ): RollingPaperMember =
            RollingPaperMember(
                externalMemberId = externalMemberId,
                inviteSlug = inviteSlug,
                createdAt = Instant.now(),
            )
    }
}
