package core.persistence.rollingPaper.repository

import core.domain.rollingPaper.aggregate.RollingPaperReport
import core.domain.rollingPaper.port.outbound.RollingPaperReportConflictException
import core.domain.rollingPaper.port.outbound.RollingPaperReportPersistencePort
import core.entity.rollingPaper.RollingPaperReportEntity
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository

@Repository
class RollingPaperReportRepository(
    private val rollingPaperReportJpaRepository: RollingPaperReportJpaRepository,
) : RollingPaperReportPersistencePort {
    /**
     * IDENTITY PK 라 INSERT 가 save 시점에 즉시 수행된다 → 중복 신고 UNIQUE 충돌이 이 호출 안에서 잡힌다.
     * UNIQUE(rolling_paper_id, reporter_id) 충돌일 때만 [RollingPaperReportConflictException] 으로 바꾸고, 다른 무결성 오류는 그대로 올린다.
     */
    override fun save(report: RollingPaperReport): RollingPaperReport =
        try {
            rollingPaperReportJpaRepository.save(RollingPaperReportEntity.from(report)).toDomain()
        } catch (e: DataIntegrityViolationException) {
            if (isDuplicateReportViolation(e)) throw RollingPaperReportConflictException(e)
            throw e
        }

    // MySQL 은 제약 이름을 "테이블.제약" 으로 보고하므로 마지막 마디만 비교한다.
    private fun isDuplicateReportViolation(e: DataIntegrityViolationException): Boolean =
        (e.cause as? ConstraintViolationException)
            ?.constraintName
            ?.substringAfterLast('.')
            .equals(RollingPaperReportEntity.REPORT_UNIQUE_CONSTRAINT, ignoreCase = true)
}
