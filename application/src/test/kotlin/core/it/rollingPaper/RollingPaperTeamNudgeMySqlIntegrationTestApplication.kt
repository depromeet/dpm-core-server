package core.it.rollingPaper

import core.application.common.configuration.JooqDslConfig
import core.persistence.rollingPaper.repository.RollingPaperTeamNudgeRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 팀 격려 푸시(#773) 포트 MySQL 통합 테스트 전용 최소 컨텍스트. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    RollingPaperTeamNudgeRepository::class,
)
class RollingPaperTeamNudgeMySqlIntegrationTestApplication
