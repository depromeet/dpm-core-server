package core.application.coffeeChat.banner.application.service

import core.application.coffeeChat.banner.CoffeeChatBannerTestFixture
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerExceptionCode
import core.application.coffeeChat.banner.application.exception.CoffeeChatBannerNotFoundException
import core.application.coffeeChat.banner.application.exception.InvalidCoffeeChatBannerException
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.image.vo.ImageId
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.inOrder
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatBannerCommandServiceTest {
    private val now = Instant.parse("2026-12-29T04:00:00Z")
    private val fixture = CoffeeChatBannerTestFixture(now)
    private val cohortId = fixture.createActiveCohort("19")
    private val organizer = MemberId(1L)
    private val otherOrganizer = MemberId(2L)
    private val imageId = fixture.storeImage(organizer)

    init {
        fixture.stubOrganizer(organizer, cohortId)
        fixture.stubOrganizer(otherOrganizer, cohortId)
    }

    @Test
    fun `등록한 배너는 현재 활성 기수에 저장되고 등록 시각이 남는다`() {
        val startAt = now.plus(Duration.ofHours(1))
        val endAt = now.plus(Duration.ofDays(7))

        val response = fixture.commandService.create(organizer, fixture.command(imageId, text = "신년 이벤트", startAt = startAt, endAt = endAt, displayOrder = 2))

        val saved = fixture.banners.all().single()
        assertThat(requireNotNull(saved.id).value).isEqualTo(response.bannerId)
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
                fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, startAt = startAt, endAt = endAt))
            }
        }
        assertThat(fixture.banners.all()).hasSize(1)
        assertThat(fixture.banners.all().single().endAt).isEqualTo(banner.endAt)
    }

    @Test
    fun `저장 단위인 마이크로초로 맞추면 시작과 종료가 같아지는 기간은 거부하고 받은 시각은 마이크로초로 저장한다`() {
        // 1마이크로초 안에서만 다른 두 시각은 저장하면 같은 값이 된다
        assertInvalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD) {
            fixture.commandService.create(organizer, fixture.command(imageId, startAt = now.plusNanos(100), endAt = now.plusNanos(900)))
        }
        assertThat(fixture.banners.all()).isEmpty()

        fixture.clock.now = now.plusNanos(1_234_567)
        fixture.commandService.create(organizer, fixture.command(imageId, startAt = now.plusNanos(999), endAt = now.plusNanos(1_999)))

        val saved = fixture.banners.all().single()
        assertThat(saved.startAt).isEqualTo(now)
        assertThat(saved.endAt).isEqualTo(now.plus(1, ChronoUnit.MICROS))
        assertThat(saved.createdAt).isEqualTo(now.plus(1_234, ChronoUnit.MICROS))
        assertThat(saved.updatedAt).isEqualTo(saved.createdAt)
    }

    @Test
    fun `저장할 수 있는 범위를 벗어난 노출 시각은 기간 오류로 거부하고 범위 끝 값은 받는다`() {
        val min = CoffeeChatBanner.MIN_PERIOD_AT
        val max = CoffeeChatBanner.MAX_PERIOD_AT
        val banner = fixture.saveBanner(cohortId, imageId)
        listOf(
            min.minus(1, ChronoUnit.MICROS) to now,
            Instant.parse("1899-12-31T23:59:59.999999Z") to now,
            // 율리우스력 1500-02-29 로 바뀌어 저장할 수 없는 날짜
            Instant.parse("1500-03-10T00:00:00Z") to now,
            Instant.parse("0999-12-31T23:59:59Z") to now,
            now to max.plus(1, ChronoUnit.MICROS),
            now to Instant.parse("+10000-01-01T00:00:00Z"),
            Instant.MIN to Instant.MAX,
        ).forEach { (startAt, endAt) ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD) {
                fixture.commandService.create(organizer, fixture.command(imageId, startAt = startAt, endAt = endAt))
            }
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_PERIOD) {
                fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, startAt = startAt, endAt = endAt))
            }
        }
        assertThat(fixture.banners.all()).hasSize(1)

        fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, startAt = min, endAt = max))

        val saved = fixture.banners.all().single()
        assertThat(saved.startAt).isEqualTo(min)
        assertThat(saved.endAt).isEqualTo(max)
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
            "https://example.com:0/",
            "https://example.com:65536/",
            "https://example.com/" + "a".repeat(CoffeeChatBanner.MAX_LINK_URL_LENGTH),
        ).forEach { linkUrl ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_LINK_URL) {
                fixture.commandService.create(organizer, fixture.command(imageId, linkUrl = linkUrl))
            }
        }
        assertThat(fixture.banners.all()).isEmpty()
    }

    @Test
    fun `공백이거나 255자를 넘는 문구는 거부한다`() {
        listOf("", "   ", "가".repeat(256)).forEach { text ->
            assertInvalid(CoffeeChatBannerExceptionCode.INVALID_TEXT) {
                fixture.commandService.create(organizer, fixture.command(imageId, text = text))
            }
        }
        assertThat(fixture.banners.all()).isEmpty()
    }

    @Test
    fun `표시 순서는 음수와 정수 범위의 끝 값까지 그대로 저장한다`() {
        val banner = fixture.saveBanner(cohortId, imageId)

        listOf(-1, Int.MIN_VALUE, Int.MAX_VALUE).forEach { displayOrder ->
            val created = fixture.commandService.create(organizer, fixture.command(imageId, displayOrder = displayOrder))
            assertThat(created.displayOrder).isEqualTo(displayOrder)
        }
        val updated = fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, displayOrder = -7))

        assertThat(updated.displayOrder).isEqualTo(-7)
        assertThat(fixture.banners.all().map { it.displayOrder }).containsExactly(-7, -1, Int.MIN_VALUE, Int.MAX_VALUE)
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
                requireNotNull(banner.id),
                fixture.command(newImageId, text = "이후", linkUrl = "https://example.com/new", startAt = startAt, endAt = endAt, displayOrder = 1),
            )

        val saved = fixture.banners.all().single()
        assertThat(listOf(saved.imageId, saved.text, saved.linkUrl, saved.startAt, saved.endAt, saved.displayOrder))
            .containsExactly(newImageId, "이후", "https://example.com/new", startAt, endAt, 1)
        assertThat(saved.cohortId).isEqualTo(cohortId)
        assertThat(saved.createdAt).isEqualTo(now)
        assertThat(saved.updatedAt).isEqualTo(now.plus(Duration.ofHours(2)))
        assertThat(response.bannerId).isEqualTo(requireNotNull(banner.id).value)
        assertThat(response.text).isEqualTo("이후")
    }

    @Test
    fun `종료 시각을 앞당겨 노출 중인 배너를 내릴 수 있다`() {
        val member = MemberId(9L)
        fixture.stubMember(member, listOf(cohortId))
        val banner = fixture.saveBanner(cohortId, imageId, startAt = now.minus(Duration.ofDays(1)), endAt = now.plus(Duration.ofDays(1)))
        assertThat(fixture.queryService.getVisibleBanners(member)).hasSize(1)

        fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, startAt = banner.startAt, endAt = now))

        assertThat(fixture.queryService.getVisibleBanners(member)).isEmpty()
    }

    @Test
    fun `다른 운영진이 올린 기존 이미지는 그대로 두고 수정할 수 있지만 남의 이미지로 바꿀 수는 없다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "이전")
        val othersImage = fixture.storeImage(MemberId(3L))

        fixture.commandService.update(otherOrganizer, requireNotNull(banner.id), fixture.command(imageId, text = "문구만 수정"))
        assertThat(fixture.banners.all().single().text).isEqualTo("문구만 수정")

        assertInvalid(CoffeeChatBannerExceptionCode.INVALID_IMAGE) {
            fixture.commandService.update(otherOrganizer, requireNotNull(banner.id), fixture.command(othersImage))
        }
        assertThat(fixture.banners.all().single().imageId).isEqualTo(imageId)
    }

    @Test
    fun `다른 기수의 배너와 없는 배너는 수정할 수 없다`() {
        val previousCohortId = fixture.createCohort("18")
        val previous = fixture.saveBanner(previousCohortId, imageId, text = "18기")

        assertThatThrownBy { fixture.commandService.update(organizer, requireNotNull(previous.id), fixture.command(imageId, text = "변경")) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        assertThatThrownBy { fixture.commandService.update(organizer, CoffeeChatBannerId(999L), fixture.command(imageId)) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        assertThat(fixture.banners.all().single().text).isEqualTo("18기")
    }

    @Test
    fun `활성 기수가 바뀌면 이전 기수 운영진은 새 기수의 배너를 등록·수정할 수 없다`() {
        // 요청 권한은 이전 기수 기준으로 통과했더라도, 서비스가 읽은 새 활성 기수에서는 운영진이 아니다
        val banner = fixture.saveBanner(cohortId, imageId, text = "19기")
        val nextCohortId = fixture.createActiveCohort("20")
        val nextBanner = fixture.saveBanner(nextCohortId, imageId, text = "20기")

        assertAccessDenied { fixture.commandService.create(organizer, fixture.command(imageId, text = "새 배너")) }
        assertAccessDenied { fixture.commandService.update(organizer, requireNotNull(nextBanner.id), fixture.command(imageId, text = "변경")) }
        assertAccessDenied { fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, text = "변경")) }

        assertThat(fixture.banners.all().map { it.text to it.cohortId }).containsExactly("19기" to cohortId, "20기" to nextCohortId)
    }

    @Test
    fun `새 기수에서도 운영진이면 새 배너는 새 기수에 등록되고 이전 기수가 된 배너는 수정할 수 없다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "19기")
        val nextCohortId = fixture.createActiveCohort("20")
        fixture.members.stubRole(organizer, nextCohortId, RoleType.Organizer, previousCohortIds = listOf(cohortId))

        assertThatThrownBy { fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, text = "변경")) }
            .isInstanceOf(CoffeeChatBannerNotFoundException::class.java)
        val created = fixture.commandService.create(organizer, fixture.command(imageId, text = "20기"))

        assertThat(created.cohortId).isEqualTo(nextCohortId.value)
        assertThat(fixture.banners.all().map { it.text to it.cohortId }).containsExactly("19기" to cohortId, "20기" to nextCohortId)
    }

    @Test
    fun `등록과 수정은 권한과 배너를 읽기 전에 기수 잠금부터 잡는다`() {
        val banner = fixture.saveBanner(cohortId, imageId)
        val order = inOrder(fixture.members.memberActivities, fixture.members.memberRoles)
        // 배너 저장소는 Mockito 대역이 아니라서 잠금과 배너 조회의 순서는 따로 기록해 비교한다
        val calls = mutableListOf<String>()
        doAnswer {
            calls += "기수 잠금"
            null
        }.`when`(fixture.members.memberActivities).lockCohorts()
        fixture.banners.onFindById = { calls += "배너 조회" }

        fixture.commandService.create(organizer, fixture.command(imageId))
        order.verify(fixture.members.memberActivities).lockCohorts()
        order.verify(fixture.members.memberRoles).findActiveRoleAssignmentsByMemberId(organizer.value)
        assertThat(calls).containsExactly("기수 잠금")

        calls.clear()
        fixture.commandService.update(organizer, requireNotNull(banner.id), fixture.command(imageId, text = "변경"))
        order.verify(fixture.members.memberActivities).lockCohorts()
        order.verify(fixture.members.memberRoles).findActiveRoleAssignmentsByMemberId(organizer.value)
        // 수정할 배너도 잠근 뒤에 읽는다
        assertThat(calls).containsExactly("기수 잠금", "배너 조회")
    }

    @Test
    fun `현재 기수의 운영진이 아니면 입력이 올바르거나 잘못됐거나 등록·수정할 수 없다`() {
        val banner = fixture.saveBanner(cohortId, imageId, text = "기존")
        val deeper = MemberId(7L)
        val suspendedOrganizer = MemberId(8L)
        val noRole = MemberId(9L)
        fixture.members.stubRole(deeper, cohortId, RoleType.Deeper)
        fixture.members.stubRole(suspendedOrganizer, cohortId, RoleType.Organizer, status = MemberActivityStatus.SUSPENDED)
        fixture.stubMember(noRole, listOf(cohortId))

        listOf(deeper, suspendedOrganizer, noRole).forEach { memberId ->
            assertAccessDenied { fixture.commandService.create(memberId, fixture.command(imageId)) }
            assertAccessDenied { fixture.commandService.create(memberId, fixture.command(imageId, linkUrl = "http://example.com")) }
            assertAccessDenied { fixture.commandService.update(memberId, requireNotNull(banner.id), fixture.command(imageId, text = "변경")) }
        }
        assertThat(fixture.banners.all().single().text).isEqualTo("기존")
    }

    @Test
    fun `활성 기수가 없으면 등록할 수 없다`() {
        fixture.cohorts.deactivateAll()

        assertThatThrownBy { fixture.commandService.create(organizer, fixture.command(imageId)) }
            .isInstanceOf(CohortNotFoundException::class.java)
        assertThat(fixture.banners.all()).isEmpty()
    }

    private fun assertAccessDenied(block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(GlobalExceptionCode.ACCESS_DENIED)
            }
    }

    private fun assertInvalid(
        code: CoffeeChatBannerExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(InvalidCoffeeChatBannerException::class.java) { assertThat(it.getCode()).isEqualTo(code) }
    }
}
