package core.it.rollingPaper

import core.application.common.configuration.JooqDslConfig
import core.persistence.cohort.repository.CohortRepository
import core.persistence.rollingPaper.repository.RollingPaperRecipientRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 롤링페이퍼 대상 회원 조회(jOOQ) MySQL 통합 테스트 전용 최소 컨텍스트. 무거운 출석 서비스 빈을 끌어오지 않는다. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CohortRepository::class,
    RollingPaperRecipientRepository::class,
)
class RollingPaperRecipientMySqlIntegrationTestApplication
