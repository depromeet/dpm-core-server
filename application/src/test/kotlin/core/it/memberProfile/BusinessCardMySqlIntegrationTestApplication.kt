package core.it.memberProfile

import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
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
 * 명함 MySQL 통합 테스트 전용 최소 컨텍스트. 프로필 카드 조회 조건(jOOQ)과 소셜뱃지, 회원 행 잠금은 실제 구현을 쓴다.
 * 명함을 비공개로 바꿀 때 커피챗을 닫으므로 설정 저장소도 올린다.
 * 회원 삭제·활동 정지 서비스는 그 경합을 보는 테스트가 따로 올린다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CohortRepository::class,
    CohortQueryService::class,
    MemberProfileCardRepository::class,
    MemberProfileCardQueryService::class,
    SocialBadgeRepository::class,
    BusinessCardRepository::class,
    BusinessCardQueryService::class,
    BusinessCardCommandService::class,
    MemberRepository::class,
    MemberProfileRepository::class,
    CoffeeChatSettingRepository::class,
)
class BusinessCardMySqlIntegrationTestApplication
