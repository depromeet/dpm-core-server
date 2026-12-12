package core.persistence.externalMember.repository

import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.entity.refreshToken.RefreshTokenEntity
import core.persistence.refreshToken.repository.RefreshTokenJpaRepository
import org.springframework.stereotype.Repository
import java.time.Instant

/**
 * 외부인(롤링페이퍼) 리프레시 토큰 영속 어댑터.
 *
 * `refresh_tokens` 테이블을 회원 토큰과 공유하지만, 외부인 전용 쿼리(`external_member_id` 컬럼)를 사용한다.
 * 롤페 기능 종료 시 이 파일을 삭제하고 포트·JPA 전용 메서드도 함께 제거하면 된다.
 */
@Repository
class ExternalMemberRefreshTokenRepository(
    private val refreshTokenJpaRepository: RefreshTokenJpaRepository,
) : ExternalMemberRefreshTokenPersistencePort {
    override fun save(
        externalMemberId: ExternalMemberId,
        tokenHash: String,
        deviceId: String?,
        issuedAt: Instant,
        expiresAt: Instant,
        tokenJti: String,
    ) {
        refreshTokenJpaRepository.save(
            RefreshTokenEntity(
                id = 0L,
                memberId = null,
                externalMemberId = externalMemberId.value,
                tokenHash = tokenHash,
                token = null,
                deviceId = deviceId,
                issuedAt = issuedAt,
                expiresAt = expiresAt,
                rotatedAt = null,
                tokenJti = tokenJti,
                // 외부인에겐 회원 병합 개념이 없어 issued/continuation 컬럼은 null 로 둔다.
                issuedMemberId = null,
                successorTokenHash = null,
                continuationMemberId = null,
            ),
        )
    }

    override fun deleteByExternalMemberIdAndDeviceId(
        externalMemberId: ExternalMemberId,
        deviceId: String,
    ) = refreshTokenJpaRepository.deleteByExternalMemberIdAndDeviceId(externalMemberId.value, deviceId)

    override fun deleteByExternalMemberId(externalMemberId: ExternalMemberId) =
        refreshTokenJpaRepository.deleteByExternalMemberId(externalMemberId.value)

    override fun countActiveByExternalMemberId(externalMemberId: ExternalMemberId): Long =
        refreshTokenJpaRepository
            .findAllByExternalMemberId(externalMemberId.value)
            .count { it.rotatedAt == null }
            .toLong()

    override fun deleteOldestActiveExcept(
        externalMemberId: ExternalMemberId,
        keep: Int,
    ) {
        val active =
            refreshTokenJpaRepository
                .findAllByExternalMemberId(externalMemberId.value)
                .filter { it.rotatedAt == null }
                .sortedBy { it.issuedAt }
        val toDelete = active.size - keep
        if (toDelete <= 0) return
        active.take(toDelete).forEach { refreshTokenJpaRepository.deleteByTokenHash(it.tokenHash) }
    }

    override fun deleteByTokenHashIfExternal(tokenHash: String): ExternalMemberId? {
        val row =
            refreshTokenJpaRepository.findByTokenHash(tokenHash)
                ?.takeIf { it.externalMemberId != null }
                ?: return null
        val id = requireNotNull(row.externalMemberId)
        return if (refreshTokenJpaRepository.deleteExternalToken(tokenHash, id) == 1) ExternalMemberId(id) else null
    }

    override fun findExternalMemberIdByTokenHashIfNotRotated(
        tokenHash: String,
        now: Instant,
    ): ExternalMemberId? =
        refreshTokenJpaRepository.findByTokenHash(tokenHash)
            ?.takeIf { it.externalMemberId != null && it.rotatedAt == null && it.expiresAt.isAfter(now) }
            ?.let { ExternalMemberId(it.externalMemberId!!) }
}
