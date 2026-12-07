package core.domain.externalMember.port.outbound

import core.domain.externalMember.vo.ExternalMemberId
import java.time.Instant

/**
 * 외부인(롤링페이퍼) 리프레시 토큰 영속성 포트.
 *
 * 회원 리프레시 토큰([core.domain.refreshToken.port.outbound.RefreshTokenPersistencePort])과
 * 같은 `refresh_tokens` 테이블을 쓰지만, 컬럼이 다르기 때문에(`external_member_id`) 별도 포트로 분리한다.
 * 롤페 기능 종료 시 이 포트·구현체를 함께 삭제하면 된다.
 */
interface ExternalMemberRefreshTokenPersistencePort {
    /**
     * 새 토큰 행을 저장한다. 중복 token_hash 는 UNIQUE 로 거부된다(상위에서 jti 로 유일성을 보장).
     */
    fun save(
        externalMemberId: ExternalMemberId,
        tokenHash: String,
        deviceId: String?,
        issuedAt: Instant,
        expiresAt: Instant,
        tokenJti: String,
    )

    /** 동일 외부인·기기의 이전 토큰 체인을 정리한다. 로그인 시 호출. */
    fun deleteByExternalMemberIdAndDeviceId(
        externalMemberId: ExternalMemberId,
        deviceId: String,
    )

    /** 외부인의 모든 토큰을 삭제한다. 탈퇴 시 호출. */
    fun deleteByExternalMemberId(externalMemberId: ExternalMemberId)

    /** 상한 적용을 위한 활성 토큰 수 조회(회전 완료는 제외). */
    fun countActiveByExternalMemberId(externalMemberId: ExternalMemberId): Long

    /** 상한 초과분을 오래된 순으로 폐기한다. */
    fun deleteOldestActiveExcept(
        externalMemberId: ExternalMemberId,
        keep: Int,
    )

    /**
     * 토큰 해시로 외부인 세션 한 행을 삭제한다. 삭제 성공 시 외부인 id, 아니면 null.
     * 외부인 로그아웃·reissue 에서 세션을 특정하는 데 쓴다.
     */
    fun deleteByTokenHashIfExternal(tokenHash: String): ExternalMemberId?

    /** 토큰 해시로 외부인 세션의 소유자를 조회한다. (회전 유효성 확인용) */
    fun findExternalMemberIdByTokenHashIfNotRotated(
        tokenHash: String,
        now: Instant,
    ): ExternalMemberId?
}
