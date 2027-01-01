package core.it.coffeeChat.banner

import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerManagerVerifier
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.coffeeChat.banner.application.service.CoffeeChatVisibleBannerReader
import core.application.cohort.application.service.CohortCommandService
import core.application.cohort.application.service.CohortQueryService
import core.application.cohort.application.service.CohortRoleService
import core.application.common.configuration.JooqDslConfig
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.member.application.service.MemberActivityService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.support.MutableClock
import core.domain.authorization.port.outbound.RolePersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import core.persistence.authorization.repository.RoleRepository
import core.persistence.coffeeChat.banner.repository.CoffeeChatBannerRepository
import core.persistence.cohort.repository.CohortRepository
import core.persistence.image.repository.ImageRepository
import core.persistence.member.repository.MemberActivityRepository
import core.persistence.member.repository.MemberProfileCardRepository
import core.persistence.member.repository.MemberRepository
import core.persistence.member.repository.cohort.MemberCohortRepository
import core.persistence.member.repository.role.MemberRoleRepository
import org.springframework.boot.SpringBootConfiguration
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.domain.EntityScan
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * 배너 MySQL 통합 테스트 전용 최소 컨텍스트. core.application 밖 패키지라 전체 컴포넌트 스캔을 타지 않는다.
 * 회원의 기수 소속·역할·활동 상태·권한은 실제 테이블에서 읽고, 기수 잠금·삭제·전환도 실제 서비스로 실행한다.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = ["core.entity"])
@EnableJpaRepositories(basePackages = ["core.persistence"])
@Import(
    JooqDslConfig::class,
    CoffeeChatBannerRepository::class,
    CohortRepository::class,
    ImageRepository::class,
    MemberCohortRepository::class,
    MemberRoleRepository::class,
    MemberActivityRepository::class,
    MemberRepository::class,
    MemberProfileCardRepository::class,
    RoleRepository::class,
    CohortQueryService::class,
    CohortRoleService::class,
    MemberActivityService::class,
    CohortCommandService::class,
    ImageQueryService::class,
    CurrentCohortRoleResolver::class,
    CoffeeChatBannerManagerVerifier::class,
    CoffeeChatBannerCommandService::class,
    CoffeeChatBannerQueryService::class,
    CoffeeChatVisibleBannerReader::class,
)
class CoffeeChatBannerMySqlIntegrationTestApplication {
    @Bean
    fun clock(): MutableClock = MutableClock(Instant.parse("2026-12-29T04:00:00Z"))

    /** 서비스에는 이 시계가 주입된다. 시각은 [clock] 에서 읽는다. */
    @Bean
    @Primary
    fun probedClock(clock: MutableClock): ProbedClock = ProbedClock(clock)

    /** 배너 조회에는 이 포트가 주입된다. 자격은 실제 저장소([MemberProfileCardRepository])가 판정한다. */
    @Bean
    @Primary
    fun probedMemberProfileCards(repository: MemberProfileCardRepository): ProbedMemberProfileCards =
        ProbedMemberProfileCards(repository)

    /** 관리 권한 확인에는 이 포트가 주입된다. 권한은 실제 저장소([RoleRepository])가 읽는다. */
    @Bean
    @Primary
    fun probedRoles(repository: RoleRepository): ProbedRoles = ProbedRoles(repository)

    @Bean
    fun imageStoragePort(): FakeImageStoragePort = FakeImageStoragePort()

    @Bean
    fun imageStorageProperties(): ImageStorageProperties = ImageStorageProperties()
}

/** 회원 자격을 확인한 직후에 테스트가 끼어들 수 있게 한 포트. 자격 확인과 배너 조회 사이에 다른 트랜잭션이 커밋되는 순서를 만든다. */
class ProbedMemberProfileCards(
    private val delegate: MemberProfileCardPersistencePort,
) : MemberProfileCardPersistencePort {
    @Volatile var afterRead: (() -> Unit)? = null

    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? = delegate.findCurrentCohortProfile(memberId, cohortId).also { afterRead?.invoke() }
}

/** 관리 권한을 읽은 직후에 테스트가 끼어들 수 있게 한 포트. 권한 확인과 관리 목록 조회 사이에 다른 트랜잭션이 커밋되는 순서를 만든다. */
class ProbedRoles(
    private val delegate: RolePersistencePort,
) : RolePersistencePort by delegate {
    @Volatile var afterPermissionRead: (() -> Unit)? = null

    override fun findAllPermissionsByMemberIdAndRoleNames(
        memberId: MemberId,
        roleNames: List<String>,
    ): List<String> =
        delegate.findAllPermissionsByMemberIdAndRoleNames(memberId, roleNames).also { afterPermissionRead?.invoke() }
}

/**
 * 서비스가 시각을 읽는 순간에 테스트가 끼어들 수 있게 한 시계.
 * 배너 등록·수정은 트랜잭션 안에서 시각을 읽으므로, 그때의 연결 상태를 확인하는 데 쓴다.
 */
class ProbedClock(
    private val delegate: Clock,
) : Clock() {
    @Volatile var onInstant: (() -> Unit)? = null

    override fun getZone(): ZoneId = delegate.zone

    override fun withZone(zone: ZoneId): Clock = delegate.withZone(zone)

    override fun instant(): Instant {
        onInstant?.invoke()
        return delegate.instant()
    }
}
