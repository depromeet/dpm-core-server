package core.it.coffeeChat.banner

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.common.configuration.JooqDslConfig
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.member.application.exception.MemberNotFoundException
import core.application.support.MutableClock
import core.domain.member.aggregate.Member
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.vo.MemberId
import core.persistence.coffeeChat.banner.repository.CoffeeChatBannerRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.image.repository.ImageRepository
import core.persistence.member.repository.MemberRepository
import org.mockito.Mockito.mock
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Instant

/** 배너 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다. */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CoffeeChatBannerRepository::class,
    CohortRepository::class,
    ImageRepository::class,
    MemberRepository::class,
    CohortQueryService::class,
    ImageQueryService::class,
    CoffeeChatBannerCommandService::class,
    CoffeeChatBannerQueryService::class,
)
class CoffeeChatBannerMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2026-12-29T04:00:00Z"))

    @Bean
    fun imageStoragePort(): FakeImageStoragePort = FakeImageStoragePort()

    @Bean
    fun imageStorageProperties(): ImageStorageProperties = ImageStorageProperties()

    /** 회원의 기수 소속은 실제 member_cohorts 에서 읽는다. 배너 조회가 쓰지 않는 나머지 메서드는 호출되지 않는다. */
    @Bean
    fun memberQueryUseCase(members: MemberPersistencePort): MemberQueryUseCase =
        object : MemberQueryUseCase by mock(MemberQueryUseCase::class.java) {
            override fun getMemberById(memberId: MemberId): Member =
                members.findById(memberId) ?: throw MemberNotFoundException()
        }
}
