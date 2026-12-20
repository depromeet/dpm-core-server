package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperGiftEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface RollingPaperGiftJpaRepository : JpaRepository<RollingPaperGiftEntity, Long> {
    fun findByToken(token: String): RollingPaperGiftEntity?

    /** 확정·받기용 비관적 쓰기 잠금 단건 조회(SELECT ... FOR UPDATE). 호출 측 트랜잭션 안에서만 의미가 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findLockedByToken(token: String): RollingPaperGiftEntity?

    /** 보낸 목록에서 지우기(숨기기)용 비관적 쓰기 잠금 단건 조회(SELECT ... FOR UPDATE). 호출 측 트랜잭션 안에서만 의미가 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findLockedById(id: Long): RollingPaperGiftEntity?

    fun findBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): RollingPaperGiftEntity?

    /** 보낸 탭(대기 중): SENT·안 숨긴(hidden_at IS NULL) gift 를 작성 시각 내림차순(동시각이면 id 내림차순)으로. */
    fun findBySenderIdAndCohortIdAndStatusAndHiddenAtIsNullOrderByCreatedAtDescIdDesc(
        senderId: Long,
        cohortId: Long,
        status: String,
    ): List<RollingPaperGiftEntity>

    /** 받은 목록 v2 fromGift 판정: 주어진 롤페 id 중 gift 와 연결된 rolling_paper_id 만. */
    @Query("select g.rollingPaperId from RollingPaperGiftEntity g where g.rollingPaperId in :rollingPaperIds")
    fun findClaimedRollingPaperIdsIn(
        @Param("rollingPaperIds") rollingPaperIds: Set<Long>,
    ): List<Long>
}
