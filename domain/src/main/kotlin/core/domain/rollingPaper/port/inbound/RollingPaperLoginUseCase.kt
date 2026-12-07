package core.domain.rollingPaper.port.inbound

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.security.oauth.dto.OAuthAttributes

/**
 * 롤링페이퍼 외부인 로그인 유스케이스.
 *
 * 코어 회원 로그인([core.domain.member.port.inbound.HandleMemberLoginUseCase])과 완전히 분리된 경로.
 * 롤링페이퍼 기능이 종료되면 이 UseCase 와 구현체(`RollingPaperLoginService`)를 삭제하고
 * `CustomAuthenticationSuccessHandler` 의 분기만 제거하면 된다.
 */
interface RollingPaperLoginUseCase {
    fun handleLoginSuccess(
        authAttributes: OAuthAttributes,
        deviceId: String?,
    ): RollingPaperLoginResult
}

data class RollingPaperLoginResult(
    val refreshToken: String,
    val externalMemberId: ExternalMemberId,
    val isNewUser: Boolean,
)
