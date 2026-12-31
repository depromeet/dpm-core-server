package core.it.coffeeChat.talkMenu

import core.application.authorization.application.service.RoleQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuCommandService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuManagerVerifier
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuQueryService
import core.application.coffeeChat.talkMenu.application.service.CoffeeChatTalkMenuSelectionService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberActivityService
import core.application.member.application.service.MemberPurgeService
import core.application.member.application.service.access.MemberAccessService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.support.MutableClock
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.persistence.authorization.repository.RoleRepository
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import core.persistence.coffeeChat.talkMenu.repository.CoffeeChatTalkMenuRepository
import core.persistence.coffeeChat.talkMenu.repository.CoffeeChatTalkMenuSelectionRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.member.repository.MemberActivityRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.member.repository.cohort.MemberCohortRepository
import core.persistence.member.repository.role.MemberRoleRepository
import org.mockito.Mockito
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant

/**
 * 커피챗 토크 메뉴 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다.
 *
 * 토크 메뉴 관리·조회·선택 서비스와 두 저장소(jOOQ), 신청 저장소, 회원 행 잠금, 기수 잠금은 실제 구현이다.
 * 운영진 권한 재확인도 회원의 기수 소속·역할·활동 상태·권한을 실제 테이블에서 읽어 판정한다.
 * 회원 영구 삭제 서비스도 함께 올려 선택 기록이 남은 신청의 당사자를 지우는 경로를 같은 데이터에서 본다.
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
    MemberCohortRepository::class,
    MemberRoleRepository::class,
    MemberActivityRepository::class,
    RoleRepository::class,
    MemberActivityService::class,
    CurrentCohortRoleResolver::class,
    RoleQueryService::class,
    CoffeeChatRequestRepository::class,
    CoffeeChatTalkMenuRepository::class,
    CoffeeChatTalkMenuSelectionRepository::class,
    CoffeeChatTalkMenuManagerVerifier::class,
    CoffeeChatTalkMenuCommandService::class,
    CoffeeChatTalkMenuQueryService::class,
    CoffeeChatTalkMenuSelectionService::class,
    MemberPurgeService::class,
)
class CoffeeChatTalkMenuMySqlIntegrationTestApplication {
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
