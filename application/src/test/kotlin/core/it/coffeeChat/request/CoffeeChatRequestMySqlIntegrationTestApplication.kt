package core.it.coffeeChat.request

import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.request.application.service.CoffeeChatRequestHistoryQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestInboxActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestPushSendGuard
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestReminderNotifier
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleProcessor
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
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
import core.application.notification.push.application.service.InboxNotificationPushCommandService
import core.application.notification.push.application.service.InboxPushDeliveryProcessor
import core.application.notification.push.application.service.InboxPushImmediateDispatch
import core.application.notification.push.application.service.InboxPushRecoveryService
import core.application.support.FakeInboxPushProvider
import core.application.support.MutableClock
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.persistence.coffeeChat.deeper.repository.CoffeeChatDeeperRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestReminderRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import core.persistence.coffeeChat.setting.repository.CoffeeChatSettingRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import core.persistence.notification.repository.InboxNotificationRepository
import core.persistence.notification.repository.InboxPushDeliveryRepository
import core.persistence.notification.repository.NotificationRepository
import org.mockito.Mockito
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 커피챗 신청 MySQL 통합 테스트 전용 최소 컨텍스트.
 *
 * 신청 생성과 응답(상세 조회, 열람 기록, 수락·거절·철회)에 실제로 참여하는 구현을 모두 올린다: 신청 저장소(jOOQ),
 * 회원 행 잠금, 신청 가능 여부 판정과 이력 판정, 커피챗 설정, 알림함 기록과 목록(커피챗 행동 조회 포함).
 * 명함 화면(디퍼 명함 상세)과 회원 영구 삭제 서비스도 함께 올려, 신청 뒤 화면의 판정과 영구 삭제 경로를 같은 데이터에서 본다.
 * 콕 찌르기와 주기 작업(만료 전환, 무응답 안내, 리마인드), OS 푸시 발송 작업 생성·처리와 커피챗의 발송 직전 재검사도 실제 구현이다.
 * 시각은 [MutableClock] 으로 고정한다. 영구 삭제의 권한 확인은 대역이다([PURGE_ACTOR] 를 MASTER 로 답한다).
 * 푸시 공급자는 가짜라서 실제 Expo 로는 아무것도 나가지 않는다. 커밋 직후의 즉시 발송은 실행하지 않고 요청된 작업만
 * 남기며([RecordedImmediateDispatch]), 테스트가 발송 처리기나 복구 주기를 직접 불러 발송 시점을 정한다.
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
    CoffeeChatRequestReminderRepository::class,
    CoffeeChatRequestActionResolver::class,
    CoffeeChatRequestReminderNotifier::class,
    CoffeeChatRequestNudgeService::class,
    CoffeeChatRequestScheduleProcessor::class,
    CoffeeChatRequestScheduleService::class,
    CoffeeChatRequestPushSendGuard::class,
    InboxPushDeliveryRepository::class,
    NotificationRepository::class,
    InboxNotificationPushCommandService::class,
    InboxPushDeliveryProcessor::class,
    InboxPushRecoveryService::class,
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

    @Bean
    fun inboxPushProvider(): FakeInboxPushProvider = FakeInboxPushProvider()

    @Bean
    fun inboxPushImmediateDispatch(): RecordedImmediateDispatch = RecordedImmediateDispatch()

    companion object {
        /** 영구 삭제를 실행하는 MASTER 의 회원 ID. 회원 행은 없어도 된다. */
        const val PURGE_ACTOR = 9_999L
    }
}

/** 커밋 직후의 즉시 발송을 실행하지 않고, 요청된 발송 작업 ID 만 남긴다. 트랜잭션이 롤백돼도 요청한 사실은 남는다. */
class RecordedImmediateDispatch : InboxPushImmediateDispatch {
    val requested = CopyOnWriteArrayList<InboxPushDeliveryId>()

    /** 발송 작업을 남긴 직후, 그 처리의 트랜잭션이 끝나기 전에 부른다. 처리 도중에 시간이 흐른 상황을 만들 때 쓴다. */
    @Volatile var onRequested: () -> Unit = {}

    override fun afterCommit(ids: List<InboxPushDeliveryId>) {
        requested += ids
        onRequested()
    }
}
