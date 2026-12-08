package core.application.rollingPaper.presentation.resolver

import core.application.security.oauth.token.JwtTokenProvider
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.core.MethodParameter
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.context.request.ServletWebRequest

class CurrentRollingPaperPrincipalOrNullArgumentResolverTest {
    private val jwtTokenProvider = mock(JwtTokenProvider::class.java)
    private val resolver =
        CurrentRollingPaperPrincipalOrNullArgumentResolver(CurrentRollingPaperPrincipalArgumentResolver(jwtTokenProvider))
    private val parameter = mock(MethodParameter::class.java)
    private val webRequest = ServletWebRequest(MockHttpServletRequest())

    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    private fun resolve(): Any? = resolver.resolveArgument(parameter, null, webRequest, null)

    private fun login(
        subjectId: Long,
        subjectType: SubjectType,
    ) {
        `when`(jwtTokenProvider.getSubjectType("token")).thenReturn(subjectType)
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(subjectId.toString(), "token", emptyList())
    }

    @Test
    fun `비로그인이면 null 이다`() {
        assertThat(resolve()).isNull()
    }

    @Test
    fun `회원 토큰이면 Member principal 이다`() {
        login(7, SubjectType.MEMBER)
        assertThat(resolve()).isEqualTo(RollingPaperPrincipal.Member(MemberId(7)))
    }

    @Test
    fun `외부인 토큰이면 같은 숫자라도 회원이 아닌 External principal 이다`() {
        login(7, SubjectType.EXTERNAL_MEMBER)
        assertThat(resolve()).isEqualTo(RollingPaperPrincipal.External(ExternalMemberId(7)))
    }
}
