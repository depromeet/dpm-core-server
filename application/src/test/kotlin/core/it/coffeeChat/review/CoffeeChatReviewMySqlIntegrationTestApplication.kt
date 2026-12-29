package core.it.coffeeChat.review

import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.member.application.service.MemberPurgeService
import core.application.member.application.service.access.MemberAccessService
import core.application.support.MutableClock
import core.domain.authorization.vo.RoleType
import core.domain.member.vo.MemberId
import core.persistence.coffeeChat.request.repository.CoffeeChatRequestRepository
import core.persistence.coffeeChat.review.repository.CoffeeChatReviewRepository
import core.persistence.member.repository.MemberProfileRepository
import core.persistence.member.repository.MemberRepository
import org.mockito.Mockito
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant

/**
 * 커피챗 후기 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다.
 *
 * 후기 작성·조회 서비스와 후기 저장소(jOOQ), 신청 저장소, 회원 행 잠금은 실제 구현이다.
 * 회원 영구 삭제 서비스도 함께 올려 후기가 남은 신청의 당사자를 지우는 경로를 같은 데이터에서 본다.
 * 시각은 [MutableClock] 으로 고정한다. 영구 삭제의 권한 확인만 대역이다([PURGE_ACTOR] 를 MASTER 로 답한다).
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    MemberRepository::class,
    MemberProfileRepository::class,
    CoffeeChatRequestRepository::class,
    CoffeeChatReviewRepository::class,
    CoffeeChatReviewCommandService::class,
    CoffeeChatReviewQueryService::class,
    MemberPurgeService::class,
)
class CoffeeChatReviewMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2027-01-05T03:00:00Z"))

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
