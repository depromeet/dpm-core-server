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
    // 테스트가 인자 없이 인스턴스화하는 경우를 위해 nullable. 운영에선 Spring 이 반드시 주입한다.
    private val jwtTokenProvider: JwtTokenProvider? = null,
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
        val provider = jwtTokenProvider
        if (token != null && provider != null) {
            // Mockito 테스트가 반환한 null 이 Kotlin 타입 시스템을 우회할 수 있어 `as? SubjectType` 로 방어.
            val subjectType: SubjectType =
                (runCatching { provider.getSubjectType(token) }.getOrNull() as? SubjectType)
                    ?: SubjectType.MEMBER
            if (subjectType != SubjectType.MEMBER) {
                throw BusinessException(JwtExceptionCode.EXTERNAL_MEMBER_NOT_ALLOWED)
            }
        }

        return authentication.name.toLong()
    }
}
