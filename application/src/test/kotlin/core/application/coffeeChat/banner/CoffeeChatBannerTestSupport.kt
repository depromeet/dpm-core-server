package core.application.coffeeChat.banner

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerManagerVerifier
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.coffeeChat.banner.application.service.CoffeeChatVisibleBannerReader
import core.application.cohort.application.service.CohortQueryService
import core.application.image.FakeImagePersistencePort
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.member.application.service.MemberActivityService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.support.FakeCohortPersistencePort
import core.application.support.MutableClock
import core.domain.authorization.port.outbound.RolePersistencePort
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.vo.CohortId
import core.domain.image.aggregate.Image
import core.domain.image.enums.ImageContentType
import core.domain.image.vo.ImageId
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.port.outbound.MemberActivityPersistencePort
import core.domain.member.port.outbound.MemberCohortActivity
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import core.domain.member.vo.MemberRoleAssignment
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/** 실제 쿼리와 같은 조건(시작 <= now < 종료, 표시 순서 → ID 오름차순)으로 동작하는 메모리 구현. SQL 자체는 MySQL 통합 테스트에서 검증한다. */
class FakeCoffeeChatBannerPersistencePort : CoffeeChatBannerPersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, CoffeeChatBanner>()

    /** 노출 조회에 쓰인 시각과 읽은 후보 수 상한. 조회 시각의 정밀도와 후보 상한을 확인할 때 본다. */
    val visibleQueries = mutableListOf<Pair<Instant, Int>>()

    /** 배너를 ID 로 읽을 때마다 불린다. 다른 대역 호출과의 순서를 확인할 때 쓴다. */
    var onFindById: () -> Unit = {}

    @Synchronized
    override fun save(banner: CoffeeChatBanner): CoffeeChatBanner {
        val id = banner.id?.value ?: sequence.incrementAndGet()
        val saved = copy(banner, CoffeeChatBannerId(id))
        rows[id] = saved
        return copy(saved, saved.id)
    }

    @Synchronized
    override fun findById(bannerId: CoffeeChatBannerId): CoffeeChatBanner? {
        onFindById()
        return rows[bannerId.value]?.let { copy(it, it.id) }
    }

    @Synchronized
    override fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatBanner> =
        sorted(rows.values.filter { it.cohortId == cohortId })

    @Synchronized
    override fun findVisible(
        cohortId: CohortId,
        now: Instant,
        limit: Int,
    ): List<CoffeeChatBanner> {
        visibleQueries += now to limit
        return sorted(
            rows.values.filter {
                it.cohortId == cohortId && !it.startAt.isAfter(now) && it.endAt.isAfter(now)
            },
        ).take(limit)
    }

    @Synchronized
    fun all(): List<CoffeeChatBanner> = rows.values.map { copy(it, it.id) }

    @Synchronized
    fun clear() {
        rows.clear()
        visibleQueries.clear()
    }

    private fun sorted(banners: List<CoffeeChatBanner>): List<CoffeeChatBanner> =
        banners
            .sortedWith(compareBy<CoffeeChatBanner>({ it.displayOrder }, { requireNotNull(it.id).value }))
            .map { copy(it, it.id) }

    private fun copy(
        banner: CoffeeChatBanner,
        id: CoffeeChatBannerId?,
    ): CoffeeChatBanner =
        CoffeeChatBanner(
            id = id,
            cohortId = banner.cohortId,
            imageId = banner.imageId,
            text = banner.text,
            linkUrl = banner.linkUrl,
            startAt = banner.startAt,
            endAt = banner.endAt,
            displayOrder = banner.displayOrder,
            createdAt = banner.createdAt,
            updatedAt = banner.updatedAt,
        )
}

/**
 * 회원의 기수 소속·역할·활동 상태를 Mockito 포트에 심는다. 관리 권한 재확인이 실제 [CurrentCohortRoleResolver] 규칙을 타게 한다.
 * 역할별 권한은 운영 시드와 같은 방향으로 둔다(운영진·코어·마스터만 update:member).
 */
class CoffeeChatBannerMemberStubs {
    val memberCohorts: MemberCohortPersistencePort = mock(MemberCohortPersistencePort::class.java)
    val memberRoles: MemberRolePersistencePort = mock(MemberRolePersistencePort::class.java)
    val memberActivities: MemberActivityPersistencePort = mock(MemberActivityPersistencePort::class.java)
    val roles: RolePersistencePort = mock(RolePersistencePort::class.java)
    val profileCards = FakeEligibleMemberPort()

    private val roleResolver =
        CurrentCohortRoleResolver(mock(CohortQueryService::class.java), memberCohorts, memberRoles, memberActivities)

    val managerVerifier =
        CoffeeChatBannerManagerVerifier(
            roleResolver,
            memberRoles,
            memberCohorts,
            memberActivities,
            roles,
        )

    /**
     * 회원의 기수 소속을 정한다. 여러 기수를 주면 다기수 회원이다. 기본은 소속된 기수마다 활동 중인 회원이고,
     * [active] 가 false 면 소속 행만 남고 활동 자격은 없는 회원이다(활동 정지·종료, 역할 없음).
     */
    fun stubMember(
        memberId: MemberId,
        cohortIds: List<CohortId>,
        active: Boolean = true,
    ) {
        profileCards.set(memberId, if (active) cohortIds else emptyList())
        `when`(memberCohorts.findCohortIdsByMemberId(memberId.value)).thenReturn(cohortIds.map { it.value })
        cohortIds.forEach { cohortId ->
            `when`(memberCohorts.existsByMemberIdAndCohortId(memberId.value, cohortId.value)).thenReturn(true)
        }
    }

    /** [cohortId] 기수에서 활동 중인 [role] 역할 회원으로 만든다. 이전 기수 소속이 있으면 [previousCohortIds] 로 준다. */
    fun stubRole(
        memberId: MemberId,
        cohortId: CohortId,
        role: RoleType,
        previousCohortIds: List<CohortId> = emptyList(),
        status: MemberActivityStatus = MemberActivityStatus.ACTIVE,
    ) {
        stubMember(memberId, previousCohortIds + cohortId, active = status == MemberActivityStatus.ACTIVE)
        `when`(memberRoles.findActiveRoleAssignmentsByMemberId(memberId.value))
            .thenReturn(listOf(MemberRoleAssignment(role.code, cohortId)))
        `when`(memberActivities.find(memberId.value, cohortId.value))
            .thenReturn(MemberCohortActivity(memberId.value, cohortId.value, status))
        `when`(roles.findAllPermissionsByMemberIdAndRoleNames(memberId, listOf(role.code)))
            .thenReturn(PERMISSIONS.getValue(role))
    }

    fun stubOrganizer(
        memberId: MemberId,
        cohortId: CohortId,
    ) = stubRole(memberId, cohortId, RoleType.Organizer)

    companion object {
        private val PERMISSIONS =
            mapOf(
                RoleType.Organizer to listOf("read:member", "update:member", "update:attendance"),
                RoleType.Core to listOf("read:member", "update:member", "update:attendance"),
                RoleType.Deeper to listOf("read:member", "read:session"),
            )
    }
}

/** 기수별 활동 회원 자격만 흉내 낸다. 자격 조건 자체는 MySQL 통합 테스트에서 본다. */
class FakeEligibleMemberPort : MemberProfileCardPersistencePort {
    private val cohortsByMember = mutableMapOf<MemberId, List<CohortId>>()

    fun set(
        memberId: MemberId,
        cohortIds: List<CohortId>,
    ) {
        cohortsByMember[memberId] = cohortIds
    }

    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? {
        if (cohortId !in cohortsByMember[memberId].orEmpty()) return null
        return MemberProfileCard(
            memberId = memberId.value,
            name = "회원${memberId.value}",
            teamNumber = null,
            part = null,
        )
    }
}

/** Fake 포트와 실제 서비스를 조립한다. 회원의 소속·역할 조회만 외부 의존성이라 Mockito 로 둔다. */
class CoffeeChatBannerTestFixture(
    now: Instant,
) {
    val clock = MutableClock(now)
    val banners = FakeCoffeeChatBannerPersistencePort()
    val cohorts = FakeCohortPersistencePort()
    val images = FakeImagePersistencePort()
    val storage = FakeImageStoragePort()
    val members = CoffeeChatBannerMemberStubs()

    private val cohortQueryService = CohortQueryService(cohorts)
    private val imageQueryService = ImageQueryService(images, storage, ImageStorageProperties(), clock)

    // 기수 잠금은 Mockito 포트라 아무 일도 하지 않는다. 잠금이 실제로 막는 순서는 MySQL 통합 테스트에서 본다.
    private val memberActivityService =
        MemberActivityService(members.memberActivities, mock(MemberPersistencePort::class.java), cohortQueryService)

    val commandService =
        CoffeeChatBannerCommandService(banners, memberActivityService, images, members.managerVerifier, clock)
    val queryService =
        CoffeeChatBannerQueryService(
            banners,
            cohortQueryService,
            CoffeeChatVisibleBannerReader(banners, cohortQueryService, members.profileCards),
            imageQueryService,
            members.managerVerifier,
            clock,
        )

    fun createCohort(value: String): CohortId = requireNotNull(cohorts.save(Cohort(value = value)).id)

    fun createActiveCohort(value: String = "19"): CohortId = createCohort(value).also { cohorts.activate(it) }

    fun storeImage(owner: MemberId): ImageId {
        val id = ImageId(images.images.size + 1L)
        images.images[id] = Image(id, owner, "images/banner-${id.value}", ImageContentType.PNG, 10L, clock.instant())
        return id
    }

    fun stubMember(
        memberId: MemberId,
        cohortIds: List<CohortId>,
        active: Boolean = true,
    ) = members.stubMember(memberId, cohortIds, active)

    fun stubOrganizer(
        memberId: MemberId,
        cohortId: CohortId,
    ) = members.stubOrganizer(memberId, cohortId)

    fun saveBanner(
        cohortId: CohortId,
        imageId: ImageId,
        text: String = "배너",
        startAt: Instant = clock.instant().minus(Duration.ofDays(1)),
        endAt: Instant = clock.instant().plus(Duration.ofDays(1)),
        displayOrder: Int = 0,
        linkUrl: String = LINK_URL,
    ): CoffeeChatBanner =
        banners.save(
            CoffeeChatBanner(
                cohortId = cohortId,
                imageId = imageId,
                text = text,
                linkUrl = linkUrl,
                startAt = startAt,
                endAt = endAt,
                displayOrder = displayOrder,
                createdAt = clock.instant(),
                updatedAt = clock.instant(),
            ),
        )

    fun command(
        imageId: ImageId,
        text: String = "커피챗 후기 남기고 선물 받기",
        linkUrl: String = LINK_URL,
        startAt: Instant = clock.instant(),
        endAt: Instant = clock.instant().plus(Duration.ofDays(7)),
        displayOrder: Int = 0,
    ): CoffeeChatBannerSaveCommand = CoffeeChatBannerSaveCommand(imageId, text, linkUrl, startAt, endAt, displayOrder)

    companion object {
        const val LINK_URL = "https://example.com/events/coffee-chat"
    }
}
