package core.persistence.rollingPaper.repository

import core.entity.rollingPaper.RollingPaperReportEntity
import org.springframework.data.jpa.repository.JpaRepository

interface RollingPaperReportJpaRepository : JpaRepository<RollingPaperReportEntity, Long>
