package core.application.coffeeChat.request.domain

import core.domain.coffeeChat.request.service.CoffeeChatProposedTimeRule
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRequestContent
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.OffsetDateTime

class CoffeeChatProposedTimeRuleTest {
    @Test
    fun `정각과 30분만 격자에 맞는다`() {
        listOf("2027-01-04T19:00:00+09:00", "2027-01-04T19:30:00+09:00", "2027-01-04T00:00:00+09:00", "1969-12-31T23:30:00Z")
            .forEach { assertThat(CoffeeChatProposedTimeRule.isOnGrid(at(it))).describedAs(it).isTrue() }
        listOf("2027-01-04T19:15:00+09:00", "2027-01-04T19:00:01+09:00", "2027-01-04T19:00:00.000001+09:00", "1969-12-31T23:59:59Z")
            .forEach { assertThat(CoffeeChatProposedTimeRule.isOnGrid(at(it))).describedAs(it).isFalse() }
    }

    @Test
    fun `요일과 시각은 KST 로 바꿔 본다`() {
        val mondayMorning = listOf(line(DayOfWeek.MONDAY, 7 * 60, 9 * 60))

        // UTC 로는 일요일 22:00 ~ 24:00 이지만 KST 로는 월요일 07:00 ~ 09:00 이다.
        assertThat(within("2027-01-03T22:00:00Z", mondayMorning)).isTrue()
        assertThat(within("2027-01-04T00:00:00Z", mondayMorning)).isTrue()
        assertThat(within("2027-01-04T07:00:00Z", mondayMorning)).isFalse()
        assertThat(within("2027-01-03T07:00:00+09:00", mondayMorning)).isFalse()
    }

    @Test
    fun `줄의 시작과 끝 시각을 모두 포함하고 줄 사이의 빈 시간은 받지 않는다`() {
        val lines =
            listOf(
                line(DayOfWeek.MONDAY, 10 * 60, 12 * 60),
                line(DayOfWeek.MONDAY, 12 * 60, 13 * 60),
                line(DayOfWeek.MONDAY, 19 * 60, 21 * 60),
                line(DayOfWeek.WEDNESDAY, 15 * 60, 16 * 60),
            )

        listOf("10:00", "11:30", "12:00", "12:30", "13:00", "19:00", "21:00").forEach {
            assertThat(within("2027-01-04T$it:00+09:00", lines)).describedAs(it).isTrue()
        }
        listOf("09:30", "13:30", "15:00", "18:30", "21:30", "00:00").forEach {
            assertThat(within("2027-01-04T$it:00+09:00", lines)).describedAs(it).isFalse()
        }
        assertThat(within("2027-01-06T15:00:00+09:00", lines)).isTrue()
        assertThat(within("2027-01-04T10:00:00+09:00", emptyList())).isFalse()
    }

    @Test
    fun `24시에 끝나는 줄이라도 다음 날 0시는 다음 날 요일의 줄로만 본다`() {
        val sundayNight = listOf(line(DayOfWeek.SUNDAY, 23 * 60, 24 * 60))
        val sundayNightAndMondayDawn = sundayNight + line(DayOfWeek.MONDAY, 0, 60)

        assertThat(within("2027-01-03T23:00:00+09:00", sundayNight)).isTrue()
        assertThat(within("2027-01-03T23:30:00+09:00", sundayNight)).isTrue()
        // 일요일 줄의 끝(24:00)과 같은 순간이지만 KST 로는 월요일이다. 월요일 줄이 없으면 받지 않는다.
        assertThat(within("2027-01-04T00:00:00+09:00", sundayNight)).isFalse()
        assertThat(within("2027-01-04T00:30:00+09:00", sundayNight)).isFalse()
        assertThat(within("2027-01-03T00:00:00+09:00", sundayNight)).isFalse()
        // 월요일 00:00 부터 시작하는 줄이 있으면 그 줄로 받는다.
        assertThat(within("2027-01-04T00:00:00+09:00", sundayNightAndMondayDawn)).isTrue()
        assertThat(within("2027-01-04T01:00:00+09:00", sundayNightAndMondayDawn)).isTrue()
        // 매일 23:00 ~ 24:00 인 줄도 어느 요일의 00:00 을 받지 않는다.
        val everyNight = listOf(CoffeeChatAvailableTime.of(DayOfWeek.values().toSet(), 23 * 60, 24 * 60, null))
        assertThat(within("2027-01-04T00:00:00+09:00", everyNight)).isFalse()
        assertThat(within("2027-01-04T23:30:00+09:00", everyNight)).isTrue()
    }

    @Test
    fun `신청 내용과 링크는 문자열로 바꿔도 이야기와 링크가 드러나지 않는다`() {
        val url = CoffeeChatOpenChatUrl.of("https://open.kakao.com/o/sAbCdEfg")
        val content =
            CoffeeChatRequestContent.of(
                receiverId = MemberId(2),
                story = "비밀 이야기",
                firstProposedAt = Instant.parse("2027-01-04T10:00:00Z"),
                secondProposedAt = Instant.parse("2027-01-04T11:00:00Z"),
                place = CoffeeChatPlace.of("카페", "서울", "https://naver.me/abc"),
                openChatUrl = url,
            )

        assertThat(url.toString()).doesNotContain("sAbCdEfg", "open.kakao.com")
        assertThat(content.toString()).doesNotContain("비밀 이야기", "open.kakao.com", "sAbCdEfg")
        assertThat(url).isEqualTo(CoffeeChatOpenChatUrl.restore("https://open.kakao.com/o/sAbCdEfg"))
    }

    private fun at(text: String): Instant = OffsetDateTime.parse(text).toInstant()

    private fun within(
        text: String,
        lines: List<CoffeeChatAvailableTime>,
    ): Boolean = CoffeeChatProposedTimeRule.isWithinAvailableRange(at(text), lines)

    private fun line(
        day: DayOfWeek,
        startMinute: Int,
        endMinute: Int,
    ) = CoffeeChatAvailableTime.of(setOf(day), startMinute, endMinute, null)
}
