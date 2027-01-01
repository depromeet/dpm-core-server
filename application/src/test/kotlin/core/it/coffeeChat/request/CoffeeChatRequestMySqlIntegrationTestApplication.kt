package core.it.coffeeChat.request

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.request.application.service.CoffeeChatRequestHistoryQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestInboxActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingCommandService
import core.application.coffeeChat.setting.application.service.CoffeeChatSettingQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.member.application.service.MemberPurgeService
import core.application.member.application.service.access.MemberAccessService
import core.application.memberProfile.application.service.BusinessCardCommandService
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.support.MutableClock
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.persistence.coffeeChat.deeper.repository.CoffeeChatDeeperRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import core.persistence.coffeeChat.setting.repository.CoffeeChatSettingRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import core.persistence.notification.repository.InboxNotificationRepository
import org.mockito.Mockito
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant

/**
 * 커피챗 신청 MySQL 통합 테스트 전용 최소 컨텍스트.
 *
 * 신청 생성과 응답(상세 조회, 열람 기록, 수락·거절·철회)에 실제로 참여하는 구현을 모두 올린다: 신청 저장소(jOOQ),
 * 회원 행 잠금, 신청 가능 여부 판정과 이력 판정, 커피챗 설정, 알림함 기록과 목록(커피챗 행동 조회 포함).
 * 명함 화면(디퍼 명함 상세)과 회원 영구 삭제 서비스도 함께 올려, 신청 뒤 화면의 판정과 영구 삭제 경로를 같은 데이터에서 본다.
 * 시각은 [MutableClock] 으로 고정한다. 영구 삭제의 권한 확인만 대역이다([PURGE_ACTOR] 를 MASTER 로 답한다).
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
    BusinessCardCommandService::class,
    CoffeeChatSettingRepository::class,
    CoffeeChatSettingCommandService::class,
    CoffeeChatSettingQueryService::class,
    CoffeeChatDeeperRepository::class,
    CoffeeChatDeeperQueryService::class,
    CoffeeChatRequestRepository::class,
    CoffeeChatRequestHistoryQueryService::class,
    CoffeeChatRequestEligibilityChecker::class,
    CoffeeChatRequestCommandService::class,
    CoffeeChatRequestResponseService::class,
    CoffeeChatRequestQueryService::class,
    CoffeeChatRequestInboxActionResolver::class,
    InboxNotificationRepository::class,
    InboxNotificationCommandService::class,
    InboxNotificationQueryService::class,
    MemberPurgeService::class,
)
class CoffeeChatRequestMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2026-12-29T03:00:00Z"))

    @Bean
    fun memberAccessService(): MemberAccessService =
        Mockito.mock(MemberAccessService::class.java).also {
            Mockito.`when`(it.getRoleType(MemberId(PURGE_ACTOR))).thenReturn(RoleType.Master)
        }

    companion object {
        /** 영구 삭제를 실행하는 MASTER 의 회원 ID. 회원 행은 없어도 된다. */
        const val PURGE_ACTOR = 9_999L
    }
}
