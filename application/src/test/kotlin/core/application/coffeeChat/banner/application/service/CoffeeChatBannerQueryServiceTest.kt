package core.application.coffeeChat.banner.application.service

import core.application.coffeeChat.banner.CoffeeChatBannerTestFixture
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.image.application.exception.ImageStorageUnavailableException
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.banner.port.inbound.CoffeeChatBannerQueryUseCase
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatBannerQueryServiceTest {
    private val now = Instant.parse("2026-12-29T04:00:00Z")
    private val fixture = CoffeeChatBannerTestFixture(now)
    private val cohortId = fixture.createActiveCohort("19")
    private val organizer = MemberId(1L)
    private val deeper = MemberId(2L)
    private val imageId = fixture.storeImage(organizer)

    init {
        fixture.stubOrganizer(organizer, cohortId)
        fixture.stubMember(deeper, listOf(cohortId))
    }

    @Test
    fun `노출 시작 직전에는 보이지 않고 시작 시각부터 보인다`() {
        val startAt = now.plus(Duration.ofHours(1))
        val banner = fixture.saveBanner(cohortId, imageId, startAt = startAt, endAt = startAt.plus(Duration.ofDays(1)))

        fixture.clock.now = startAt.minusMillis(1)
        assertThat(visibleIds()).isEmpty()

        fixture.clock.now = startAt
        assertThat(visibleIds()).containsExactly(banner.id)
    }

    @Test
    fun `노출 종료 직전까지 보이고 종료 시각부터 보이지 않는다`() {
        val endAt = now.plus(Duration.ofHours(1))
        val banner = fixture.saveBanner(cohortId, imageId, startAt = now.minus(Duration.ofDays(1)), endAt = endAt)

        fixture.clock.now = endAt.minusMillis(1)
        assertThat(visibleIds()).containsExactly(banner.id)

        fixture.clock.now = endAt
        assertThat(visibleIds()).isEmpty()
    }

    @Test
    fun `노출 중인 배너가 4개 이상이면 표시 순서가 작은 것부터 3개만, 순서가 같으면 먼저 등록한 것부터 준다`() {
        val orderTwoFirst = fixture.saveBanner(cohortId, imageId, text = "순서2-먼저", displayOrder = 2)
        val orderFive = fixture.saveBanner(cohortId, imageId, text = "순서5", displayOrder = 5)
        val orderZero = fixture.saveBanner(cohortId, imageId, text = "순서0", displayOrder = 0)
        val orderTwoLater = fixture.saveBanner(cohortId, imageId, text = "순서2-나중", displayOrder = 2)
        fixture.saveBanner(cohortId, imageId, text = "종료", displayOrder = 0, endAt = now)
        fixture.saveBanner(cohortId, imageId, text = "예정", displayOrder = 0, startAt = now.plusSeconds(1))

        val result = fixture.queryService.getVisibleBanners(deeper)

        assertThat(result).hasSize(CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS)
        assertThat(result.map { it.id }).containsExactly(orderZero.id, orderTwoFirst.id, orderTwoLater.id)
        assertThat(result.map { it.id }).doesNotContain(orderFive.id)
    }

    @Test
    fun `배너가 없거나 모두 기간 밖이면 빈 목록이다`() {
        assertThat(fixture.queryService.getHomeBanners(deeper).banners).isEmpty()

        fixture.saveBanner(cohortId, imageId, startAt = now.minus(Duration.ofDays(2)), endAt = now.minus(Duration.ofDays(1)))
        fixture.saveBanner(cohortId, imageId, startAt = now.plus(Duration.ofDays(1)), endAt = now.plus(Duration.ofDays(2)))

        assertThat(fixture.queryService.getHomeBanners(deeper).banners).isEmpty()
        assertThat(fixture.storage.calls).isEmpty()
    }

    @Test
    fun `다른 기수의 배너는 노출 기간이어도 보이지 않는다`() {
        val previousCohortId = fixture.createCohort("18")
        fixture.saveBanner(previousCohortId, imageId, text = "18기")
        val current = fixture.saveBanner(cohortId, imageId, text = "19기")

        assertThat(visibleIds()).containsExactly(current.id)
    }

    @Test
    fun `이전 기수에만 속한 회원은 현재 기수와 이전 기수 배너 모두 받지 않는다`() {
        val previousCohortId = fixture.createCohort("18")
        val previousMember = MemberId(3L)
        fixture.stubMember(previousMember, listOf(previousCohortId))
        fixture.saveBanner(previousCohortId, imageId, text = "18기")
        fixture.saveBanner(cohortId, imageId, text = "19기")

        assertThat(fixture.queryService.getVisibleBanners(previousMember)).isEmpty()
        assertThat(fixture.storage.calls).isEmpty()
    }

    @Test
    fun `기수 소속이 없는 회원은 배너를 받지 않는다`() {
        val noCohortMember = MemberId(4L)
        fixture.stubMember(noCohortMember, emptyList())
        fixture.saveBanner(cohortId, imageId)

        assertThat(fixture.queryService.getVisibleBanners(noCohortMember)).isEmpty()
    }

    @Test
    fun `현재 기수 소속이 남아 있어도 활동 자격이 없으면 배너를 받지 않고 이미지 읽기 URL 도 만들지 않는다`() {
        val inactiveMember = MemberId(8L)
        fixture.stubMember(inactiveMember, listOf(cohortId), active = false)
        fixture.saveBanner(cohortId, imageId)

        assertThat(fixture.queryService.getHomeBanners(inactiveMember).banners).isEmpty()
        assertThat(fixture.storage.calls).isEmpty()
        assertThat(fixture.banners.visibleQueries).isEmpty()

        assertThat(fixture.queryService.getHomeBanners(deeper).banners).hasSize(1)
        assertThat(fixture.storage.calls).containsExactly("par-read")
    }

    @Test
    fun `이전 기수와 현재 기수에 모두 속한 회원은 현재 기수 배너만 받는다`() {
        // 기수 ID 가 큰 쪽이 최신 소속이다. 이전 기수를 먼저 만들어 현재 기수 ID 가 더 크게 한다.
        val fixture = CoffeeChatBannerTestFixture(now)
        val previousCohortId = fixture.createCohort("17")
        val currentCohortId = fixture.createActiveCohort("19")
        val multiCohortMember = MemberId(5L)
        fixture.stubMember(multiCohortMember, listOf(previousCohortId, currentCohortId))
        val image = fixture.storeImage(organizer)
        fixture.saveBanner(previousCohortId, image, text = "17기")
        val current = fixture.saveBanner(currentCohortId, image, text = "19기")

        val result = fixture.queryService.getVisibleBanners(multiCohortMember)

        assertThat(result.map { it.id }).containsExactly(current.id)
        assertThat(result.single().text).isEqualTo("19기")
    }

    @Test
    fun `나중에 만든 기수 소속이 더 있어도 활성 기수 소속이면 활성 기수 배너를 받는다`() {
        // 기수 생성 순서와 활성화 순서가 다르다: 20기를 먼저 만들어 두었거나 19기를 다시 활성화한 경우
        val laterCohortId = fixture.createCohort("20")
        val member = MemberId(6L)
        fixture.stubMember(member, listOf(cohortId, laterCohortId))
        val laterOnlyMember = MemberId(7L)
        fixture.stubMember(laterOnlyMember, listOf(laterCohortId))
        val current = fixture.saveBanner(cohortId, imageId, text = "19기")
        fixture.saveBanner(laterCohortId, imageId, text = "20기")

        assertThat(fixture.queryService.getVisibleBanners(member).map { it.id }).containsExactly(current.id)
        assertThat(fixture.queryService.getVisibleBanners(laterOnlyMember)).isEmpty()

        // 20기가 활성화되면 같은 회원이 20기 배너를 받는다
        fixture.cohorts.activate(laterCohortId)
        assertThat(fixture.queryService.getVisibleBanners(member).map { it.text }).containsExactly("20기")
        assertThat(fixture.queryService.getVisibleBanners(deeper)).isEmpty()
    }

    @Test
    fun `활성 기수가 없으면 홈 배너는 빈 목록이고 관리 목록은 찾을 수 없다`() {
        fixture.saveBanner(cohortId, imageId)
        fixture.cohorts.deactivateAll()

        assertThat(fixture.queryService.getVisibleBanners(deeper)).isEmpty()
        assertThatThrownBy { fixture.queryService.getManagementBanners(organizer) }.isInstanceOf(CohortNotFoundException::class.java)
    }

    @Test
    fun `홈 배너에는 운영진이 올린 이미지의 만료 시각이 있는 읽기 URL 이 담긴다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "문구")

        val response = fixture.queryService.getHomeBanners(deeper).banners.single()

        assertThat(response.bannerId).isEqualTo(requireNotNull(banner.id).value)
        assertThat(response.text).isEqualTo("문구")
        assertThat(response.linkUrl).isEqualTo(CoffeeChatBannerTestFixture.LINK_URL)
        assertThat(response.imageUrl).contains("images/banner-${imageId.value}")
        assertThat(response.imageUrlExpiresAt).isEqualTo(now.plusSeconds(60))
        assertThat(fixture.storage.calls).containsExactly("par-read")
        assertThat(response.toString()).doesNotContain(response.imageUrl)
    }

    @Test
    fun `이미지 읽기 URL 을 만들지 못한 배너만 빠지고 나머지는 노출한다`() {
        val missingImage = fixture.saveBanner(cohortId, ImageId(999L), text = "이미지 없음", displayOrder = 0)
        val normal = fixture.saveBanner(cohortId, imageId, text = "정상", displayOrder = 1)

        assertThat(visibleIds()).containsExactly(normal.id).doesNotContain(missingImage.id)

        fixture.storage.createParFailure = ImageStorageUnavailableException()
        assertThat(visibleIds()).isEmpty()
    }

    @Test
    fun `API 를 거치지 않고 저장된 https 가 아닌 링크의 배너는 노출하지 않고 이미지 URL 도 만들지 않는다`() {
        listOf("http://example.com", "dpmcore://coffee-chat", "example.com/events", "javascript:alert(1)").forEach { linkUrl ->
            fixture.saveBanner(cohortId, imageId, text = "잘못된 링크", linkUrl = linkUrl)
        }

        assertThat(visibleIds()).isEmpty()
        assertThat(fixture.storage.calls).isEmpty()
    }

    @Test
    fun `내려줄 수 없는 배너는 건너뛰고 같은 순서의 다음 배너로 3개를 채운다`() {
        val first = fixture.saveBanner(cohortId, imageId, text = "1", displayOrder = 0)
        fixture.saveBanner(cohortId, imageId, text = "잘못된 링크", displayOrder = 1, linkUrl = "http://example.com")
        val second = fixture.saveBanner(cohortId, imageId, text = "2", displayOrder = 2)
        fixture.saveBanner(cohortId, ImageId(999L), text = "이미지 없음", displayOrder = 3)
        val third = fixture.saveBanner(cohortId, imageId, text = "3", displayOrder = 4)
        val fourth = fixture.saveBanner(cohortId, imageId, text = "4", displayOrder = 5)

        val result = fixture.queryService.getVisibleBanners(deeper)

        assertThat(result.map { it.id }).containsExactly(first.id, second.id, third.id).doesNotContain(fourth.id)
        // 3개가 모이면 멈춘다: 네 번째 배너의 읽기 URL 은 만들지 않는다
        assertThat(fixture.storage.calls).hasSize(CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS)
    }

    @Test
    fun `후보는 상한까지만 읽고 그 안에서 채우지 못하면 모인 만큼만 준다`() {
        val cap = CoffeeChatBannerQueryService.MAX_VISIBLE_BANNER_CANDIDATES
        val normal = fixture.saveBanner(cohortId, imageId, text = "정상", displayOrder = 0)
        repeat(cap - 1) { fixture.saveBanner(cohortId, imageId, text = "잘못된 링크", displayOrder = 1, linkUrl = "http://example.com") }
        val beyondCap = fixture.saveBanner(cohortId, imageId, text = "상한 밖", displayOrder = 2)

        assertThat(visibleIds()).containsExactly(normal.id).doesNotContain(beyondCap.id)
        assertThat(fixture.banners.visibleQueries.map { it.second }).containsOnly(cap)

        // 이미지를 읽을 수 없는 후보만 있어도 읽기 URL 발급 시도는 상한을 넘지 않는다
        fixture.banners.clear()
        fixture.storage.calls.clear()
        fixture.storage.createParFailure = ImageStorageUnavailableException()
        repeat(cap + 5) { fixture.saveBanner(cohortId, imageId, text = "발급 실패") }

        assertThat(visibleIds()).isEmpty()
        assertThat(fixture.storage.calls).hasSize(cap)
    }

    @Test
    fun `상한 바로 안쪽의 정상 배너는 앞의 후보가 모두 빠져도 노출한다`() {
        val cap = CoffeeChatBannerQueryService.MAX_VISIBLE_BANNER_CANDIDATES
        repeat(cap - 1) { fixture.saveBanner(cohortId, imageId, text = "잘못된 링크", displayOrder = 0, linkUrl = "http://example.com") }
        val lastCandidate = fixture.saveBanner(cohortId, imageId, text = "정상", displayOrder = 1)

        assertThat(visibleIds()).containsExactly(lastCandidate.id)
    }

    @Test
    fun `조회 시각은 저장 단위인 마이크로초로 맞춰 비교한다`() {
        val endAt = now.plus(Duration.ofHours(1))
        val banner = fixture.saveBanner(cohortId, imageId, startAt = now, endAt = endAt)

        fixture.clock.now = endAt.minusNanos(1)
        assertThat(visibleIds()).containsExactly(banner.id)
        fixture.clock.now = now.plusNanos(999)
        assertThat(visibleIds()).containsExactly(banner.id)

        assertThat(fixture.banners.visibleQueries.map { it.first })
            .containsExactly(endAt.minus(1, ChronoUnit.MICROS), now)
    }

    @Test
    fun `현재 기수의 운영진이 아니면 관리 목록을 볼 수 없다`() {
        fixture.saveBanner(cohortId, imageId)
        val coreMember = MemberId(8L)
        fixture.members.stubRole(coreMember, cohortId, RoleType.Core)
        fixture.members.stubRole(deeper, cohortId, RoleType.Deeper)

        assertThat(fixture.queryService.getManagementBanners(coreMember).banners).hasSize(1)
        assertAccessDenied { fixture.queryService.getManagementBanners(deeper) }
        assertAccessDenied { fixture.queryService.getManagementBanners(MemberId(99L)) }

        // 활성 기수가 바뀌면 이전 기수 운영진은 새 기수의 관리 목록을 볼 수 없다
        val nextCohortId = fixture.createActiveCohort("20")
        fixture.saveBanner(nextCohortId, imageId, text = "20기")
        assertAccessDenied { fixture.queryService.getManagementBanners(organizer) }
    }

    @Test
    fun `관리 목록은 현재 기수의 배너를 기간이 지난 것과 예정인 것까지 표시 순서대로 준다`() {
        val previousCohortId = fixture.createCohort("18")
        fixture.saveBanner(previousCohortId, imageId, text = "18기")
        val ended = fixture.saveBanner(cohortId, imageId, text = "종료", displayOrder = 1, startAt = now.minus(Duration.ofDays(3)), endAt = now.minus(Duration.ofDays(2)))
        val visible = fixture.saveBanner(cohortId, imageId, text = "노출 중", displayOrder = 2)
        val scheduled = fixture.saveBanner(cohortId, imageId, text = "예정", displayOrder = 0, startAt = now.plus(Duration.ofDays(2)), endAt = now.plus(Duration.ofDays(3)))

        val result = fixture.queryService.getManagementBanners(organizer).banners

        assertThat(result.map { it.bannerId }).containsExactly(requireNotNull(scheduled.id).value, requireNotNull(ended.id).value, requireNotNull(visible.id).value)
        assertThat(result.map { it.cohortId }).containsOnly(cohortId.value)
        // 시각은 KST 로 내려준다 (04:00Z - 3일 = 12-26 13:00 KST)
        assertThat(result[1].startAt.toString()).isEqualTo("2026-12-26T13:00")
        assertThat(result[1].imageId).isEqualTo(imageId.value)
        assertThat(fixture.storage.calls).isEmpty()
    }

    private fun visibleIds() = fixture.queryService.getVisibleBanners(deeper).map { it.id }

    private fun assertAccessDenied(block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(GlobalExceptionCode.ACCESS_DENIED)
            }
    }
}
