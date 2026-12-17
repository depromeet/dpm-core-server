package core.application.memberProfile.presentation.controller

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.RequestMapping

/**
 * 소셜뱃지 API 경로·HTTP 메서드·권한 표현식이 의도와 다르게 변경되는 것을 방지한다.
 */
class SocialBadgeContractControllerTest {
    private fun endpoints(vararg controllers: Class<*>): Set<String> =
        controllers
            .flatMap { controller ->
                val prefix =
                    AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping::class.java)
                        ?.path
                        ?.firstOrNull()
                        .orEmpty()
                controller.declaredMethods
                    .filterNot { it.isSynthetic || it.isBridge }
                    .mapNotNull { method ->
                        val mapping =
                            AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                                ?: return@mapNotNull null
                        val authority =
                            AnnotatedElementUtils
                                .findMergedAnnotation(method, PreAuthorize::class.java)
                                ?.value
                                ?: "permitAll"
                        "${mapping.method.single()} $prefix${mapping.path.firstOrNull().orEmpty()} $authority"
                    }
            }.toSet()

    @Test
    fun `소셜뱃지 API 경로와 권한은 고정이다`() {
        assertThat(
            endpoints(
                SocialBadgeQueryController::class.java,
                SocialBadgeCommandController::class.java,
            ),
        ).containsExactlyInAnyOrder(
            "GET /v1/members/me/profile/social-badges isAuthenticated()",
            "PUT /v1/members/me/profile/social-badges isAuthenticated()",
            "DELETE /v1/members/me/profile/social-badges/{type} isAuthenticated()",
        )
    }
}
