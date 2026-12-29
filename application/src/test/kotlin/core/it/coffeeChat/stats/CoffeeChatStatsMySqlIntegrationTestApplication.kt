package core.it.coffeeChat.stats

import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.stats.application.service.CoffeeChatStatsQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.application.support.MutableClock
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import core.persistence.coffeeChat.review.repository.CoffeeChatReviewRepository
import core.persistence.coffeeChat.stats.repository.CoffeeChatStatsRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import core.persistence.notification.repository.InboxNotificationRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant

/**
 * 명함의 커피챗 지표 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다.
 *
 * 지표 조회 서비스와 집계 저장소(jOOQ), 명함 접근 규칙(현재 기수 활동 회원, 명함 등록)은 실제 구현이다.
 * 신청 응답 서비스(수락·거절·철회)와 후기 작성 서비스도 함께 올려, 운영 경로로 만든 행이 집계에 어떻게 잡히는지 본다.
 * 시각은 [MutableClock] 으로 고정한다.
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
    MemberProfileCardQueryService::class,
    SocialBadgeRepository::class,
    BusinessCardRepository::class,
    BusinessCardQueryService::class,
    CoffeeChatRequestRepository::class,
    CoffeeChatRequestResponseService::class,
    InboxNotificationRepository::class,
    InboxNotificationCommandService::class,
    CoffeeChatReviewRepository::class,
    CoffeeChatReviewCommandService::class,
    CoffeeChatStatsRepository::class,
    CoffeeChatStatsQueryService::class,
)
class CoffeeChatStatsMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2027-01-20T03:00:00Z"))
}
