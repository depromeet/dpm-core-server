package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperGiftEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock

interface RollingPaperGiftJpaRepository : JpaRepository<RollingPaperGiftEntity, Long> {
    fun findByToken(token: String): RollingPaperGiftEntity?

    /** 확정·받기용 비관적 쓰기 잠금 단건 조회(SELECT ... FOR UPDATE). 호출 측 트랜잭션 안에서만 의미가 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findLockedByToken(token: String): RollingPaperGiftEntity?

    fun findBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): RollingPaperGiftEntity?

    /** 보낸 탭(대기 중): SENT gift 를 작성 시각 내림차순(동시각이면 id 내림차순)으로. */
    fun findBySenderIdAndCohortIdAndStatusOrderByCreatedAtDescIdDesc(
        senderId: Long,
        cohortId: Long,
        status: String,
    ): List<RollingPaperGiftEntity>
}
