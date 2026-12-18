package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperGiftEntity
import org.springframework.data.jpa.repository.JpaRepository

interface RollingPaperGiftJpaRepository : JpaRepository<RollingPaperGiftEntity, Long> {
    fun findByToken(token: String): RollingPaperGiftEntity?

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
