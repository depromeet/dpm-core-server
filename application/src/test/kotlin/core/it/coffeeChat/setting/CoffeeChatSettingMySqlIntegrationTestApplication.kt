package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.persistence.coffeeChat.setting.repository.CoffeeChatSettingRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/**
 * 커피챗 설정 MySQL 통합 테스트 전용 최소 컨텍스트.
 * 회원 행 잠금·자격 조회·활성 기수 조회(jOOQ)와 설정 저장소(JPA)가 같은 트랜잭션을 쓴다.
 * [MemberRepository] 는 회원 영구 삭제 경로(회원 행 잠금 → hardDeleteById)를 그대로 실행하려고 넣었다.
 * [BusinessCardRepository] 는 열기 요청의 본인 명함 확인에, [BusinessCardCommandService] 는 명함 공개 여부 변경에 쓰인다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CohortRepository::class,
    CohortQueryService::class,
    MemberRepository::class,
    MemberProfileRepository::class,
    MemberProfileCardRepository::class,
    BusinessCardRepository::class,
    SocialBadgeRepository::class,
    MemberProfileCardQueryService::class,
    BusinessCardCommandService::class,
    CoffeeChatSettingRepository::class,
    CoffeeChatSettingCommandService::class,
    CoffeeChatSettingQueryService::class,
)
class CoffeeChatSettingMySqlIntegrationTestApplication
