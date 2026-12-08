package core.application.security.resolver

import core.application.security.annotation.CurrentMemberIdOrNull
import org.springframework.core.MethodParameter
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer

/**
 * `@CurrentMemberIdOrNull` 파라미터에 로그인 회원 id 를 주입한다. 비로그인(토큰 없음·익명)이면 null.
 * `@CurrentMemberId` 와 달리 없을 때 예외를 던지지 않아 D1(초대장 미리보기)처럼 비로그인 공개 경로에 쓴다.
 */
@Component
class CurrentMemberIdOrNullArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.hasParameterAnnotation(CurrentMemberIdOrNull::class.java)

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any? {
        val authentication = SecurityContextHolder.getContext().authentication
        if (authentication == null ||
            authentication is AnonymousAuthenticationToken ||
            authentication.name == "anonymousUser"
        ) {
            return null
        }
        // MemberId 는 value class 라 Spring 이 Long 을 받아 직접 감싼다. 여기서 MemberId 로 감싸면 argument type mismatch(500).
        return authentication.name.toLongOrNull()
    }
}
