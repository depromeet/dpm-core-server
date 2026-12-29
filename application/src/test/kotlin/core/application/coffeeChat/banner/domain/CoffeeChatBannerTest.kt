package core.application.coffeeChat.banner.domain

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.cohort.vo.CohortId
import core.domain.image.vo.ImageId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class CoffeeChatBannerTest {
    private val startAt = Instant.parse("2026-12-29T00:00:00Z")
    private val endAt = Instant.parse("2026-12-30T00:00:00Z")

    @Test
    fun `노출 기간은 시작 시각을 포함하고 종료 시각을 포함하지 않는다`() {
        val banner = banner()

        assertThat(banner.isVisibleAt(startAt.minusNanos(1_000))).isFalse()
        assertThat(banner.isVisibleAt(startAt)).isTrue()
        assertThat(banner.isVisibleAt(endAt.minusNanos(1_000))).isTrue()
        assertThat(banner.isVisibleAt(endAt)).isFalse()
    }

    @Test
    fun `이동 링크는 호스트가 있는 https 주소만 받는다`() {
        listOf(
            "https://example.com",
            "https://example.com/events/coffee-chat?utm=home#top",
            "HTTPS://example.com/a",
            "https://example.com:8443/경로",
        ).forEach { assertThat(CoffeeChatBanner.isValidLinkUrl(it)).describedAs(it).isTrue() }

        listOf(
            "",
            " ",
            "http://example.com",
            "javascript:alert(1)",
            "dpmcore://coffee-chat/events",
            "//example.com/a",
            "/events/coffee-chat",
            "example.com",
            "https://",
            "https:///path-only",
            "https://trusted.example.com@evil.example.com/",
            "https://example.com/a b",
            " https://example.com",
            "https://example.com\n",
            "https://example.com/" + "a".repeat(CoffeeChatBanner.MAX_LINK_URL_LENGTH),
        ).forEach { assertThat(CoffeeChatBanner.isValidLinkUrl(it)).describedAs(it).isFalse() }
    }

    @Test
    fun `문구는 공백일 수 없고 문자 수 기준 255자까지다`() {
        assertThat(CoffeeChatBanner.isValidText("가".repeat(255))).isTrue()
        // 이모지는 UTF-16 두 단위지만 한 글자로 센다
        assertThat(CoffeeChatBanner.isValidText("😀".repeat(255))).isTrue()
        assertThat(CoffeeChatBanner.isValidText("가".repeat(256))).isFalse()
        assertThat(CoffeeChatBanner.isValidText("")).isFalse()
        assertThat(CoffeeChatBanner.isValidText("  \n ")).isFalse()
    }

    @Test
    fun `시작 시각이 종료 시각과 같거나 늦으면 만들거나 수정할 수 없다`() {
        assertThatThrownBy { banner(startAt = endAt) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { banner(startAt = endAt.plusSeconds(1)) }.isInstanceOf(IllegalArgumentException::class.java)

        val banner = banner()
        assertThatThrownBy {
            banner.update(ImageId(1), "문구", "https://example.com", endAt, endAt, 0, startAt)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(banner.endAt).isEqualTo(endAt)
    }

    private fun banner(startAt: Instant = this.startAt): CoffeeChatBanner =
        CoffeeChatBanner.create(
            cohortId = CohortId(19),
            imageId = ImageId(1),
            text = "문구",
            linkUrl = "https://example.com",
            startAt = startAt,
            endAt = endAt,
            displayOrder = 0,
            now = startAt,
        )
}
