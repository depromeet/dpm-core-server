package core.it.coffeeChat.deeper

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.persistence.coffeeChat.deeper.repository.CoffeeChatDeeperRepository
import core.persistence.coffeeChat.setting.repository.CoffeeChatSettingRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories

/**
 * 커피챗 탐색 MySQL 통합 테스트 전용 최소 컨텍스트.
 * 목록 저장소(jOOQ)와 명함·커피챗 설정·프로필 카드의 실제 구현을 함께 올려, 목록에 뜬 회원의 상세와 신청 가능 여부가
 * 같은 데이터에서 어떻게 나오는지 본다. 열기·닫기는 실제 설정 변경 서비스로 한다.
 * 신청 이력 판정 구현(CoffeeChatRequestHistoryQueryUseCase)은 아직 없으므로 올리지 않는다.
 * 그 빈 없이도 판정 컴포넌트가 만들어지는지를 이 컨텍스트가 함께 확인한다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CohortRepository::class,
    CohortQueryService::class,
    MemberProfileRepository::class,
    MemberProfileCardRepository::class,
    MemberProfileCardQueryService::class,
    SocialBadgeRepository::class,
    BusinessCardRepository::class,
    BusinessCardQueryService::class,
    CoffeeChatSettingRepository::class,
    CoffeeChatSettingCommandService::class,
    CoffeeChatSettingQueryService::class,
    CoffeeChatDeeperRepository::class,
    CoffeeChatRequestEligibilityChecker::class,
    CoffeeChatDeeperQueryService::class,
)
class CoffeeChatDeeperMySqlIntegrationTestApplication
