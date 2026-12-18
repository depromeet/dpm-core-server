package core.it.rollingPaper

import core.persistence.rollingPaper.repository.RollingPaperGiftRepository
import core.persistence.rollingPaper.repository.RollingPaperMemberRepository
import core.persistence.rollingPaper.repository.RollingPaperReportRepository
import core.persistence.rollingPaper.repository.RollingPaperRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 롤링페이퍼 저장소 MySQL 통합 테스트 전용 최소 컨텍스트. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    RollingPaperRepository::class,
    RollingPaperMemberRepository::class,
    RollingPaperReportRepository::class,
    RollingPaperGiftRepository::class,
)
class RollingPaperMySqlIntegrationTestApplication
