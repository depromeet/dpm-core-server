package core.persistence.refreshToken.repository

import core.entity.refreshToken.RefreshTokenEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface RefreshTokenJpaRepository : JpaRepository<RefreshTokenEntity, Long> {
    fun findByTokenHash(tokenHash: String): RefreshTokenEntity?

    fun findAllByMemberId(memberId: Long): List<RefreshTokenEntity>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from RefreshTokenEntity t where t.tokenHash = :tokenHash")
    fun deleteByTokenHash(
        @Param("tokenHash") tokenHash: String,
    )

    fun deleteByMemberId(memberId: Long)

    fun deleteByMemberIdAndDeviceId(
        memberId: Long,
        deviceId: String,
    )

    // ---- 외부인(롤링페이퍼) 전용. 롤페 기능 제거 시 아래 메서드들을 모두 삭제해도 멤버 경로는 영향 없음. ----

    fun findAllByExternalMemberId(externalMemberId: Long): List<RefreshTokenEntity>

    fun deleteByExternalMemberIdAndDeviceId(
        externalMemberId: Long,
        deviceId: String,
    )

    @Modifying(flushAutomatically = true)
    @Query("delete from RefreshTokenEntity t where t.externalMemberId = :externalMemberId")
    fun deleteByExternalMemberId(
        @Param("externalMemberId") externalMemberId: Long,
    )

    @Modifying(flushAutomatically = true)
    @Query("delete from RefreshTokenEntity t where t.tokenHash = :hash and t.externalMemberId = :id")
    fun deleteExternalToken(
        @Param("hash") hash: String,
        @Param("id") id: Long,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update RefreshTokenEntity t set t.rotatedAt = :rotatedAt where t.tokenHash = :tokenHash")
    fun markRotated(
        @Param("tokenHash") tokenHash: String,
        @Param("rotatedAt") rotatedAt: Instant,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshTokenEntity t where t.expiresAt < :now")
    fun deleteExpired(
        @Param("now") now: Instant,
    ): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from RefreshTokenEntity t where t.rotatedAt is not null and t.rotatedAt < :threshold")
    fun deleteRotatedBefore(
        @Param("threshold") threshold: Instant,
    ): Int
}
