package core.application.coffeeChat.banner.application.service

import core.application.coffeeChat.banner.CoffeeChatBannerTestFixture
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerExceptionCode
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.exception.InvalidCoffeeChatBannerException
import core.application.cohort.application.exception.CohortNotFoundException
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.image.vo.ImageId
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CoffeeChatBannerCommandServiceTest {
    private val now = Instant.parse("2026-12-29T04:00:00Z")
    private val fixture = CoffeeChatBannerTestFixture(now)
    private val cohortId = fixture.createActiveCohort("19")
    private val organizer = MemberId(1L)
    private val otherOrganizer = MemberId(2L)
    private val imageId = fixture.storeImage(organizer)

    @Test
    fun `등록한 배너는 현재 활성 기수에 저장되고 등록 시각이 남는다`() {
        val startAt = now.plus(Duration.ofHours(1))
        val endAt = now.plus(Duration.ofDays(7))

        val response = fixture.commandService.create(organizer, fixture.command(imageId, text = "신년 이벤트", startAt = startAt, endAt = endAt, displayOrder = 2))

        val saved = fixture.banners.all().single()
        assertThat(saved.id!!.value).isEqualTo(response.bannerId)
        assertThat(saved.cohortId).isEqualTo(cohortId)
        assertThat(listOf(saved.imageId, saved.text, saved.linkUrl, saved.startAt, saved.endAt, saved.displayOrder))
            .containsExactly(imageId, "신년 이벤트", CoffeeChatBannerTestFixture.LINK_URL, startAt, endAt, 2)
        assertThat(saved.createdAt).isEqualTo(now)
        assertThat(saved.updatedAt).isEqualTo(now)
        assertThat(response.cohortId).isEqualTo(cohortId.value)
        // 응답 시각은 KST (05:00Z = 14:00 KST)
        assertThat(response.startAt.toString()).isEqualTo("2026-12-29T14:00")
    }

    @Test
    fun `시작 시각이 종료 시각과 같거나 늦으면 등록과 수정을 거부한다`() {
        val banner = fixture.saveBanner(cohortId, imageId)
        listOf(now to now, now.plusSeconds(1) to now).forEach { (startAt, endAt) ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD) {
                fixture.commandService.create(organizer, fixture.command(imageId, startAt = startAt, endAt = endAt))
            }
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD) {
                fixture.commandService.update(organizer, banner.id!!, fixture.command(imageId, startAt = startAt, endAt = endAt))
            }
        }
        assertThat(fixture.banners.all()).hasSize(1)
        assertThat(fixture.banners.all().single().endAt).isEqualTo(banner.endAt)
    }

    @Test
    fun `https 가 아니거나 형식이 잘못된 링크는 거부한다`() {
        listOf(
            "http://example.com",
            "javascript:alert(1)",
            "dpmcore://coffee-chat",
            "/events",
            "",
            "https://trusted.example.com@evil.example.com/",
            "https://example.com/" + "a".repeat(CoffeeChatBanner.MAX_LINK_URL_LENGTH),
        ).forEach { linkUrl ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_LINK_URL) {
                fixture.commandService.create(organizer, fixture.command(imageId, linkUrl = linkUrl))
            }
        }
        assertThat(fixture.banners.all()).isEmpty()
    }

    @Test
    fun `공백이거나 255자를 넘는 문구와 음수 표시 순서는 거부한다`() {
        listOf("", "   ", "가".repeat(256)).forEach { text ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_TEXT) {
                fixture.commandService.create(organizer, fixture.command(imageId, text = text))
            }
        }
        assertInvalid(CoffeeChatBannerExceptionCode.INVALID_DISPLAY_ORDER) {
            fixture.commandService.create(organizer, fixture.command(imageId, displayOrder = -1))
        }
        assertThat(fixture.banners.all()).isEmpty()
    }

    @Test
    fun `없는 이미지나 다른 회원이 올린 이미지로는 등록할 수 없다`() {
        val othersImage = fixture.storeImage(otherOrganizer)
        listOf(ImageId(0L), ImageId(999L), othersImage).forEach { invalidImageId ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_IMAGE) {
                fixture.commandService.create(organizer, fixture.command(invalidImageId))
            }
        }
        assertThat(fixture.banners.all()).isEmpty()
    }

    @Test
    fun `수정하면 모든 값이 바뀌고 기수와 등록 시각은 그대로다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "이전", displayOrder = 3)
        val newImageId = fixture.storeImage(organizer)
        fixture.clock.now = now.plus(Duration.ofHours(2))
        val startAt = now.plus(Duration.ofDays(1))
        val endAt = now.plus(Duration.ofDays(2))

        val response =
            fixture.commandService.update(
                organizer,
                banner.id!!,
                fixture.command(newImageId, text = "이후", linkUrl = "https://example.com/new", startAt = startAt, endAt = endAt, displayOrder = 1),
            )

        val saved = fixture.banners.all().single()
        assertThat(listOf(saved.imageId, saved.text, saved.linkUrl, saved.startAt, saved.endAt, saved.displayOrder))
            .containsExactly(newImageId, "이후", "https://example.com/new", startAt, endAt, 1)
        assertThat(saved.cohortId).isEqualTo(cohortId)
        assertThat(saved.createdAt).isEqualTo(now)
        assertThat(saved.updatedAt).isEqualTo(now.plus(Duration.ofHours(2)))
        assertThat(response.bannerId).isEqualTo(banner.id!!.value)
        assertThat(response.text).isEqualTo("이후")
    }

    @Test
    fun `종료 시각을 앞당겨 노출 중인 배너를 내릴 수 있다`() {
        val member = MemberId(9L)
        fixture.stubMember(member, listOf(cohortId))
        val banner = fixture.saveBanner(cohortId, imageId, startAt = now.minus(Duration.ofDays(1)), endAt = now.plus(Duration.ofDays(1)))
        assertThat(fixture.queryService.getVisibleBanners(member)).hasSize(1)

        fixture.commandService.update(organizer, banner.id!!, fixture.command(imageId, startAt = banner.startAt, endAt = now))

        assertThat(fixture.queryService.getVisibleBanners(member)).isEmpty()
    }

    @Test
    fun `다른 운영진이 올린 기존 이미지는 그대로 두고 수정할 수 있지만 남의 이미지로 바꿀 수는 없다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "이전")
        val othersImage = fixture.storeImage(MemberId(3L))

        fixture.commandService.update(otherOrganizer, banner.id!!, fixture.command(imageId, text = "문구만 수정"))
        assertThat(fixture.banners.all().single().text).isEqualTo("문구만 수정")

        assertInvalid(CoffeeChatBannerExceptionCode.INVALID_IMAGE) {
            fixture.commandService.update(otherOrganizer, banner.id!!, fixture.command(othersImage))
        }
        assertThat(fixture.banners.all().single().imageId).isEqualTo(imageId)
    }

    @Test
    fun `다른 기수의 배너와 없는 배너는 수정할 수 없다`() {
        val previousCohortId = fixture.createCohort("18")
        val previous = fixture.saveBanner(previousCohortId, imageId, text = "18기")

        assertThatThrownBy { fixture.commandService.update(organizer, previous.id!!, fixture.command(imageId, text = "변경")) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        assertThatThrownBy { fixture.commandService.update(organizer, CoffeeChatBannerId(999L), fixture.command(imageId)) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        assertThat(fixture.banners.all().single().text).isEqualTo("18기")
    }

    @Test
    fun `활성 기수가 바뀌면 이전 기수가 된 배너는 수정할 수 없고 새 배너는 새 기수에 등록된다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "19기")
        val nextCohortId = fixture.createActiveCohort("20")

        assertThatThrownBy { fixture.commandService.update(organizer, banner.id!!, fixture.command(imageId, text = "변경")) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        val created = fixture.commandService.create(organizer, fixture.command(imageId, text = "20기"))

        assertThat(created.cohortId).isEqualTo(nextCohortId.value)
        assertThat(fixture.banners.all().map { it.text to it.cohortId }).containsExactly("19기" to cohortId, "20기" to nextCohortId)
    }

    @Test
    fun `활성 기수가 없으면 등록할 수 없다`() {
        fixture.cohorts.deactivateAll()

        assertThatThrownBy { fixture.commandService.create(organizer, fixture.command(imageId)) }
            .isInstanceOf(CohortNotFoundException::class.java)
        assertThat(fixture.banners.all()).isEmpty()
    }

    private fun assertInvalid(
        code: CoffeeChatBannerExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(InvalidCoffeeChatBannerException::class.java) { assertThat(it.getCode()).isEqualTo(code) }
    }
}
