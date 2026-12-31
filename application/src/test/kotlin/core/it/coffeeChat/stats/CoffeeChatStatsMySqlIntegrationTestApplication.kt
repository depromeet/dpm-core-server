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
import core.persistence.member.repository.cohort.MemberCohortRepository
import core.persistence.member.repository.oauth.MemberOAuthRepository
import core.persistence.member.repository.role.MemberRoleRepository
import core.persistence.member.repository.team.MemberTeamRepository
import core.persistence.memberProfile.repository.BusinessCardRepository
import core.persistence.memberProfile.repository.SocialBadgeRepository
import core.persistence.membercredential.repository.MemberCredentialRepository
import core.persistence.notification.repository.InboxNotificationRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.ImportSelector
import org.springframework.core.type.AnnotationMetadata
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.util.ClassUtils
import java.time.Instant

/**
 * 명함의 커피챗 지표 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다.
 *
 * 지표 조회 서비스와 집계 저장소(jOOQ), 명함 접근 규칙(현재 기수 활동 회원, 명함 등록)은 실제 구현이다.
 * 신청 응답 서비스(수락·거절·철회)와 후기 작성 서비스도 함께 올려, 운영 경로로 만든 행이 집계에 어떻게 잡히는지 본다.
 * 시각은 [MutableClock] 으로 고정한다.
 *
 * 신청 응답 서비스가 푸시 기록 창구를 주입받는 코드와 합쳐진 경우에만 [PushRecordingBeansWhenPresent] 가 그 빈을 더 올린다.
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
    // 회원 탈퇴가 실제로 거치는 소속·역할·로그인 정보 정리
    MemberTeamRepository::class,
    MemberCohortRepository::class,
    MemberRoleRepository::class,
    MemberOAuthRepository::class,
    MemberCredentialRepository::class,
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
    PushRecordingBeansWhenPresent::class,
)
class CoffeeChatStatsMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2027-01-20T03:00:00Z"))
}

/**
 * 푸시 발송 기능이 같은 코드에 있을 때만 푸시 기록에 필요한 빈을 올린다. 그 기능이 합쳐지면 신청 응답 서비스가 푸시 기록
 * 창구를 주입받아, 빈이 없으면 이 컨텍스트가 뜨지 않는다. 그 기능이 없는 코드에서는 클래스가 없으므로 이름으로만 가리키고,
 * 있는 것만 고른다. 푸시는 이 테스트의 관심사가 아니라서 커밋 직후 발송은 실행하지 않고 요청만 받아 두는 구현을 쓴다.
 */
class PushRecordingBeansWhenPresent : ImportSelector {
    override fun selectImports(importingClassMetadata: AnnotationMetadata): Array<String> {
        val present = PUSH_RECORDING_BEANS.filter { ClassUtils.isPresent(it, javaClass.classLoader) }
        // 일부만 있으면 컨텍스트가 뜨는 도중에 알기 어려운 오류가 난다. 모두 있을 때만 올린다.
        return if (present.size == PUSH_RECORDING_BEANS.size) present.toTypedArray() else emptyArray()
    }

    private companion object {
        val PUSH_RECORDING_BEANS =
            listOf(
                "core.persistence.notification.repository.InboxPushDeliveryRepository",
                "core.application.notification.push.application.service.InboxNotificationPushCommandService",
                "core.it.coffeeChat.request.RecordedImmediateDispatch",
            )
    }
}
