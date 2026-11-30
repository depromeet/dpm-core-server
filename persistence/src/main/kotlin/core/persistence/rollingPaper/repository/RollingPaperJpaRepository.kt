package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperEntity
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface RollingPaperJpaRepository : JpaRepository<RollingPaperEntity, Long> {
    fun existsBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): Boolean

    fun findByIdAndDeletedAtIsNull(id: Long): RollingPaperEntity?

    /**
     * 두 사람 사이(양방향) 삭제되지 않은 롤페를 최신순으로 조회한다.
     * created_at 동률이면 id 로 2차 정렬한다. 호출 측에서 Pageable(0, 1) 로 가장 최근 1건만 가져간다.
     */
    @Query(
        """
        SELECT rp FROM RollingPaperEntity rp
        WHERE rp.deletedAt IS NULL
          AND ((rp.senderId = :memberAId AND rp.receiverId = :memberBId)
            OR (rp.senderId = :memberBId AND rp.receiverId = :memberAId))
        ORDER BY rp.createdAt DESC, rp.id DESC
        """,
    )
    fun findLatestBetween(
        @Param("memberAId") memberAId: Long,
        @Param("memberBId") memberBId: Long,
        pageable: Pageable,
    ): List<RollingPaperEntity>
}
