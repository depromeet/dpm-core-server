package core.application.rollingPaper.presentation.resolver

import core.application.common.exception.UnauthorizedException
import core.application.rollingPaper.presentation.annotation.CurrentRollingPaperPrincipal
import core.application.security.oauth.token.JwtTokenProvider
import core.domain.auth.vo.SubjectType
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.core.MethodParameter
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer

/**
 * `@CurrentRollingPaperPrincipal` 파라미터를 토큰의 subject_type 에 따라 분기해 해석한다.
 * - MEMBER → [RollingPaperPrincipal.Member]
 * - EXTERNAL_MEMBER → [RollingPaperPrincipal.External]
 *
 * 롤페 기능 종료 시 이 리졸버와 어노테이션·sealed 타입을 함께 삭제한다.
 */
@Component
class CurrentRollingPaperPrincipalArgumentResolver(
    // 테스트가 인자 없이 인스턴스화하는 경우를 위해 nullable. 운영에선 Spring 이 반드시 주입한다.
    private val jwtTokenProvider: JwtTokenProvider? = null,
) : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.hasParameterAnnotation(CurrentRollingPaperPrincipal::class.java)

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any {
        val authentication: Authentication =
            SecurityContextHolder.getContext().authentication
                ?: throw UnauthorizedException()
        if (authentication is AnonymousAuthenticationToken || authentication.name == "anonymousUser") {
            throw UnauthorizedException()
        }

        val subjectId = authentication.name.toLong()
        val token = authentication.credentials as? String
        val provider = jwtTokenProvider
        val subjectType: SubjectType =
            (token?.let { provider?.let { p -> runCatching { p.getSubjectType(it) }.getOrNull() } } as? SubjectType)
                ?: SubjectType.MEMBER

        return when (subjectType) {
            SubjectType.MEMBER -> RollingPaperPrincipal.Member(MemberId(subjectId))
            SubjectType.EXTERNAL_MEMBER -> RollingPaperPrincipal.External(ExternalMemberId(subjectId))
        }
    }
}
