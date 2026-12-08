package core.application.rollingPaper.presentation.resolver

import core.application.rollingPaper.presentation.annotation.CurrentRollingPaperPrincipalOrNull
import org.springframework.core.MethodParameter
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer

/**
 * `@CurrentRollingPaperPrincipalOrNull` 파라미터를 해석한다.
 * 비로그인(토큰 없음·익명·숫자 아닌 subject)이면 null, 로그인이면 [CurrentRollingPaperPrincipalArgumentResolver] 에 위임해
 * subject_type 에 따라 Member / External 로 나눈다.
 */
@Component
class CurrentRollingPaperPrincipalOrNullArgumentResolver(
    private val principalResolver: CurrentRollingPaperPrincipalArgumentResolver,
) : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.hasParameterAnnotation(CurrentRollingPaperPrincipalOrNull::class.java)

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any? {
        val authentication = SecurityContextHolder.getContext().authentication
        if (authentication == null ||
            authentication is AnonymousAuthenticationToken ||
            authentication.name.toLongOrNull() == null
        ) {
            return null
        }
        return principalResolver.resolveArgument(parameter, mavContainer, webRequest, binderFactory)
    }
}
