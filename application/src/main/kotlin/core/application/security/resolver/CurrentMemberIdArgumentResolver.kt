package core.application.security.resolver

import core.application.common.exception.BusinessException
import core.application.common.exception.UnauthorizedException
import core.application.security.annotation.CurrentMemberId
import core.application.security.oauth.exception.JwtExceptionCode
import core.application.security.oauth.token.JwtTokenProvider
import core.domain.auth.vo.SubjectType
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
 * `@CurrentMemberId` 는 회원(Member) 전용이다.
 *
 * 외부인(롤링페이퍼)의 토큰이 회원 id 로 해석되면 다른 회원 계정을 조작할 수 있어
 * 토큰의 `subject_type` claim 을 확인해 [SubjectType.MEMBER] 가 아니면 403 을 던진다.
 * 외부인은 `@CurrentRollingPaperPrincipal`(롤페 Resolver) 로만 식별된다.
 */
@Component
class CurrentMemberIdArgumentResolver(
    private val jwtTokenProvider: JwtTokenProvider,
) : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.hasParameterAnnotation(CurrentMemberId::class.java)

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

        val token = authentication.credentials as? String
        if (token != null) {
            val subjectType =
                runCatching { jwtTokenProvider.getSubjectType(token) }
                    .getOrDefault(SubjectType.MEMBER)
            if (subjectType != SubjectType.MEMBER) {
                throw BusinessException(JwtExceptionCode.EXTERNAL_MEMBER_NOT_ALLOWED)
            }
        }

        return authentication.name.toLong()
    }
}
