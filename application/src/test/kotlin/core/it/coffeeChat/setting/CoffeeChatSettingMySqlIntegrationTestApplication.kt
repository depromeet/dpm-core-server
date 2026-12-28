package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.common.configuration.JooqDslConfig
import core.persistence.coffeeChat.setting.repository.CoffeeChatSettingRepository
import core.persistence.member.repository.MemberProfileRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/** 커피챗 설정 MySQL 통합 테스트 전용 최소 컨텍스트. 회원 행 잠금(jOOQ)과 설정 저장소(JPA)가 같은 트랜잭션을 쓴다. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    MemberProfileRepository::class,
    CoffeeChatSettingRepository::class,
    CoffeeChatSettingCommandService::class,
    CoffeeChatSettingQueryService::class,
)
class CoffeeChatSettingMySqlIntegrationTestApplication
