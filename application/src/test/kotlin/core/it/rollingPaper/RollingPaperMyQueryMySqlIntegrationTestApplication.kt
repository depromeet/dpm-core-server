package core.it.rollingPaper

import core.application.common.configuration.JooqDslConfig
import core.persistence.externalMember.repository.ExternalMemberRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.rollingPaper.repository.RollingPaperMemberRepository
import core.persistence.rollingPaper.repository.RollingPaperRecipientRepository
import core.persistence.rollingPaper.repository.RollingPaperRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 내 롤링페이퍼 조회(#768) 포트 MySQL 통합 테스트 전용 최소 컨텍스트. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    RollingPaperRepository::class,
    RollingPaperMemberRepository::class,
    RollingPaperRecipientRepository::class,
    ExternalMemberRepository::class,
    MemberProfileCardRepository::class,
)
class RollingPaperMyQueryMySqlIntegrationTestApplication
