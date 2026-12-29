package core.application.coffeeChat.banner

import core.application.coffeeChat.banner.application.dto.CoffeeChatBannerSaveCommand
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerCommandService
import core.application.coffeeChat.banner.application.service.CoffeeChatBannerQueryService
import core.application.cohort.application.service.CohortQueryService
import core.application.image.FakeImagePersistencePort
import core.application.image.FakeImageStoragePort
import core.application.image.application.properties.ImageStorageProperties
import core.application.image.application.service.ImageQueryService
import core.application.support.FakeCohortPersistencePort
import core.application.support.MutableClock
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.vo.CohortId
import core.domain.image.aggregate.Image
import core.domain.image.enums.ImageContentType
import core.domain.image.vo.ImageId
import core.domain.member.aggregate.Member
import core.domain.member.aggregate.MemberCohort
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberCohortId
import core.domain.member.vo.MemberId
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/** 실제 쿼리와 같은 조건(시작 <= now < 종료, 표시 순서 → ID 오름차순)으로 동작하는 메모리 구현. SQL 자체는 MySQL 통합 테스트에서 검증한다. */
class FakeCoffeeChatBannerPersistencePort : CoffeeChatBannerPersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, CoffeeChatBanner>()

    @Synchronized
    override fun save(banner: CoffeeChatBanner): CoffeeChatBanner {
        val id = banner.id?.value ?: sequence.incrementAndGet()
        val saved = copy(banner, CoffeeChatBannerId(id))
        rows[id] = saved
        return copy(saved, saved.id)
    }

    @Synchronized
    override fun findById(bannerId: CoffeeChatBannerId): CoffeeChatBanner? =
        rows[bannerId.value]?.let { copy(it, it.id) }

    @Synchronized
    override fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatBanner> =
        sorted(rows.values.filter { it.cohortId == cohortId })

    @Synchronized
    override fun findVisible(
        cohortId: CohortId,
        now: Instant,
        limit: Int,
    ): List<CoffeeChatBanner> =
        sorted(
            rows.values.filter {
                it.cohortId == cohortId && !it.startAt.isAfter(now) && it.endAt.isAfter(now)
            },
        ).take(limit)

    @Synchronized
    fun all(): List<CoffeeChatBanner> = rows.values.map { copy(it, it.id) }

    @Synchronized
    fun clear() = rows.clear()

    private fun sorted(banners: List<CoffeeChatBanner>): List<CoffeeChatBanner> =
        banners.sortedWith(compareBy<CoffeeChatBanner>({ it.displayOrder }, { it.id!!.value })).map { copy(it, it.id) }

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

/** Fake 포트와 실제 서비스를 조립한다. 회원 조회만 외부 의존성이라 Mockito 로 둔다. */
class CoffeeChatBannerTestFixture(
    now: Instant,
) {
    val clock = MutableClock(now)
    val banners = FakeCoffeeChatBannerPersistencePort()
    val cohorts = FakeCohortPersistencePort()
    val images = FakeImagePersistencePort()
    val storage = FakeImageStoragePort()
    val memberQueryUseCase: MemberQueryUseCase = mock(MemberQueryUseCase::class.java)

    private val cohortQueryService = CohortQueryService(cohorts)
    private val imageQueryService = ImageQueryService(images, storage, ImageStorageProperties(), clock)

    val commandService = CoffeeChatBannerCommandService(banners, cohortQueryService, images, clock)
    val queryService =
        CoffeeChatBannerQueryService(banners, cohortQueryService, memberQueryUseCase, imageQueryService, clock)

    fun createCohort(value: String): CohortId = cohorts.save(Cohort(value = value)).id!!

    fun createActiveCohort(value: String = "19"): CohortId = createCohort(value).also { cohorts.activate(it) }

    fun storeImage(owner: MemberId): ImageId {
        val id = ImageId(images.images.size + 1L)
        images.images[id] = Image(id, owner, "images/banner-${id.value}", ImageContentType.PNG, 10L, clock.instant())
        return id
    }

    /** 회원의 기수 소속을 정한다. 여러 기수를 주면 다기수 회원이다. */
    fun stubMember(
        memberId: MemberId,
        cohortIds: List<CohortId>,
    ) {
        `when`(memberQueryUseCase.getMemberById(memberId)).thenReturn(
            Member(
                id = memberId,
                name = "테스트",
                signupEmail = "member${memberId.value}@example.com",
                status = MemberStatus.ACTIVE,
                memberCohorts =
                    cohortIds.mapIndexed {
                            index,
                            cohortId,
                        ->
                        MemberCohort(MemberCohortId(index + 1L), memberId, cohortId)
                    },
            ),
        )
    }

    fun saveBanner(
        cohortId: CohortId,
        imageId: ImageId,
        text: String = "배너",
        startAt: Instant = clock.instant().minus(Duration.ofDays(1)),
        endAt: Instant = clock.instant().plus(Duration.ofDays(1)),
        displayOrder: Int = 0,
    ): CoffeeChatBanner =
        banners.save(
            CoffeeChatBanner.create(
                cohortId = cohortId,
                imageId = imageId,
                text = text,
                linkUrl = LINK_URL,
                startAt = startAt,
                endAt = endAt,
                displayOrder = displayOrder,
                now = clock.instant(),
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
