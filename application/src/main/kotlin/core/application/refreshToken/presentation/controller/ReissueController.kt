package core.application.refreshToken.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.refreshToken.application.service.RefreshTokenService
import core.application.refreshToken.presentation.response.TokenResponse
import core.application.rollingPaper.application.service.RollingPaperSessionService
import core.application.security.oauth.token.JwtTokenProvider
import core.application.security.oauth.token.JwtTokenResolver
import core.application.security.properties.TokenProperties
import core.domain.auth.vo.SubjectType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class ReissueController(
    private val refreshTokenService: RefreshTokenService,
    private val tokenProperties: TokenProperties,
    // 외부인 리프레시 분기용. 롤페 기능 제거 시 세 필드와 아래 분기만 삭제한다.
    private val rollingPaperSessionService: RollingPaperSessionService,
    private val tokenResolver: JwtTokenResolver,
    private val tokenProvider: JwtTokenProvider,
) : ReissueApi {
    @GetMapping("/v1/reissue")
    override fun reissue(
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): CustomResponse<TokenResponse> {
        val reissueResult =
            if (isExternalMemberRequest(request)) {
                rollingPaperSessionService.reissue(request, response)
            } else {
                refreshTokenService.reissue(request, response)
            }
        return CustomResponse.ok(TokenResponse.of(reissueResult, tokenProperties))
    }

    /**
     * 요청의 리프레시 토큰 후보 중 하나라도 `subject_type=EXTERNAL_MEMBER` 면 외부인 경로로 분기.
     * 하위 호환을 위해 어떤 토큰도 external 이 아니면 기존 회원 경로를 탄다.
     */
    private fun isExternalMemberRequest(request: HttpServletRequest): Boolean =
        tokenResolver
            .resolveRefreshTokenCandidatesFromRequest(request)
            .asSequence()
            .filter { tokenProvider.validateToken(it) }
            .any {
                runCatching { tokenProvider.getSubjectType(it) }
                    .getOrDefault(SubjectType.MEMBER) == SubjectType.EXTERNAL_MEMBER
            }
}
