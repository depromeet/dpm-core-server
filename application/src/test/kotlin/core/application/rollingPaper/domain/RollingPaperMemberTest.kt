package core.application.rollingPaper.domain

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class RollingPaperMemberTest {
    @Test
    fun `회원 참여자는 memberId 만 가진다`() {
        val member = RollingPaperMember.ofMember(MemberId(7), "aaaa0000bbbb1111")

        assertThat(member.memberId).isEqualTo(MemberId(7))
        assertThat(member.externalMemberId).isNull()
        assertThat(member.isMember).isTrue()
        assertThat(member.createdAt).isNotNull()
    }

    @Test
    fun `외부인 참여자는 externalMemberId 만 가진다`() {
        val external = RollingPaperMember.ofExternal(ExternalMemberId(7), "aaaa0000bbbb1111")

        assertThat(external.externalMemberId).isEqualTo(ExternalMemberId(7))
        assertThat(external.memberId).isNull()
        assertThat(external.isMember).isFalse()
    }

    @Test
    fun `회원과 외부인 둘 다 있으면 생성에 실패한다`() {
        assertThatThrownBy {
            RollingPaperMember(
                memberId = MemberId(1),
                externalMemberId = ExternalMemberId(1),
                inviteSlug = "aaaa0000bbbb1111",
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `회원도 외부인도 없으면 생성에 실패한다`() {
        assertThatThrownBy {
            RollingPaperMember(
                memberId = null,
                externalMemberId = null,
                inviteSlug = "aaaa0000bbbb1111",
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `slug 가 비어 있으면 생성에 실패한다`() {
        assertThatThrownBy {
            RollingPaperMember(memberId = MemberId(1), inviteSlug = " ")
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
