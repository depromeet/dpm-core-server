package core.application.common.configuration

import core.application.rollingPaper.presentation.resolver.CurrentRollingPaperPrincipalArgumentResolver
import core.application.rollingPaper.presentation.resolver.CurrentRollingPaperPrincipalOrNullArgumentResolver
import core.application.security.resolver.CurrentLoginIdentityArgumentResolver
import core.application.security.resolver.CurrentMemberIdArgumentResolver
import org.springframework.context.annotation.Configuration
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebConfig(
    private val currentMemberIdArgumentResolver: CurrentMemberIdArgumentResolver,
    private val currentLoginIdentityArgumentResolver: CurrentLoginIdentityArgumentResolver,
    // 롤페 전용. 기능 제거 시 이 필드와 아래 add 라인만 삭제하면 된다.
    private val currentRollingPaperPrincipalArgumentResolver: CurrentRollingPaperPrincipalArgumentResolver,
    private val currentRollingPaperPrincipalOrNullArgumentResolver: CurrentRollingPaperPrincipalOrNullArgumentResolver,
) : WebMvcConfigurer {
    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(currentMemberIdArgumentResolver)
        resolvers.add(currentLoginIdentityArgumentResolver)
        resolvers.add(currentRollingPaperPrincipalArgumentResolver)
        resolvers.add(currentRollingPaperPrincipalOrNullArgumentResolver)
    }
}
