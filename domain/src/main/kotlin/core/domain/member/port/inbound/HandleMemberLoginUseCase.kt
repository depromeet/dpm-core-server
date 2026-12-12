package core.domain.member.port.inbound

import core.domain.security.oauth.dto.LoginResult
import core.domain.security.oauth.dto.OAuthAttributes

interface HandleMemberLoginUseCase {
    /**
     * 멤버 로그인 처리 후 프론트엔드가 후속 분기를 이어서 처리할 수 있도록 결과를 반환함.
     *
     * @param deviceId 기기 식별자. null 이면 기기 구분 없이 새 세션 행만 추가된다.
     *
     * @author leehaneum
     * @since 2025.08.15
     */
    fun handleLoginSuccess(
        authAttributes: OAuthAttributes,
        deviceId: String? = null,
    ): LoginResult

    /**
     * 롤링페이퍼 진입점에서 승인 회원과 과거 활동 이력이 있는 회원을 로그인시킨다.
     * 신규 회원을 생성하지 않는다.
     *
     * - null 반환: 연결된 회원이 없거나 활동 이력 없는 가입 대기·반려 회원 → 외부인 로그인
     * - LoginResult(null) 반환: 회원이지만 탈퇴/삭제 → 실패 처리
     * - LoginResult(token) 반환: 정상 회원 → 멤버 토큰 발급
     */
    fun loginExistingMemberOnly(
        authAttributes: OAuthAttributes,
        deviceId: String? = null,
    ): LoginResult?
}
