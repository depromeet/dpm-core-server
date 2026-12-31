package core.application.coffeeChat.schedule.domain

import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import core.domain.coffeeChat.schedule.vo.CoffeeChatDailyAvailability
import core.domain.coffeeChat.schedule.vo.CoffeeChatSlotPolicy
import core.domain.coffeeChat.schedule.vo.CoffeeChatTimeInterval
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * 2027년 1월 달력: 1일 금요일, 월요일은 4·11·18·25일, 31일 일요일. 2월 1일은 월요일이다.
 * 소요 시간 30·60·90분은 테스트 입력일 뿐 기획에서 정한 값이 아니다.
 */
class CoffeeChatAvailableSlotCalculatorTest {
    private val calculator = CoffeeChatAvailableSlotCalculator
    private val january = YearMonth.of(2027, 1)
    private val firstMonday = LocalDate.of(2027, 1, 4)

    /** 모든 후보보다 이른 현재 시각. 지난 시각 제외가 결과에 끼어들지 않게 할 때 쓴다. */
    private val longBefore = kst("2026-12-01T00:00")

    @Test
    fun `테스트가 전제하는 요일이 실제 달력과 같다`() {
        assertThat(LocalDate.of(2026, 12, 31).dayOfWeek).isEqualTo(THURSDAY)
        assertThat(LocalDate.of(2027, 1, 1).dayOfWeek).isEqualTo(FRIDAY)
        assertThat(firstMonday.dayOfWeek).isEqualTo(MONDAY)
        assertThat(LocalDate.of(2027, 1, 31).dayOfWeek).isEqualTo(SUNDAY)
        assertThat(LocalDate.of(2027, 2, 1).dayOfWeek).isEqualTo(MONDAY)
        assertThat(LocalDate.of(2028, 2, 29).dayOfWeek).isEqualTo(TUESDAY)
    }

    @Test
    fun `선택 간격이 같아도 소요 시간이 길어질수록 마지막 시작 시각이 앞당겨진다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(30)))
            .containsExactly("18:00", "18:30", "19:00", "19:30", "20:00", "20:30")
        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("18:00", "18:30", "19:00", "19:30", "20:00")
        assertThat(startsOn(firstMonday, lines, policy(90))).containsExactly("18:00", "18:30", "19:00", "19:30")
    }

    @Test
    fun `소요 시간이 가능한 시간과 꼭 같으면 첫 시각만 남고 더 길면 그날은 신청할 수 없다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(180))).containsExactly("18:00")

        val tooLong = dayOf(firstMonday, monthly(lines, policy(210)))
        assertThat(tooLong.startTimes).isEmpty()
        assertThat(tooLong.isAvailable).isFalse()
    }

    @Test
    fun `선택 간격은 시작 시각의 간격일 뿐 소요 시간과 따로 움직인다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(30, selectionIntervalMinutes = 60)))
            .containsExactly("18:00", "19:00", "20:00")
        assertThat(startsOn(firstMonday, lines, policy(90, selectionIntervalMinutes = 60))).containsExactly("18:00", "19:00")
    }

    @Test
    fun `선택 간격 격자는 줄의 시작이 아니라 자정에 맞춘다`() {
        // 기획 확정값이 아니라 구현이 고른 기준이다. 간격이 30분이면 어느 기준이든 결과가 같다.
        val lines = listOf(line("18:30", "21:00", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(60, selectionIntervalMinutes = 60))).containsExactly("19:00", "20:00")
        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("18:30", "19:00", "19:30", "20:00")
    }

    @Test
    fun `같은 요일에서 맞닿은 두 줄은 이어진 한 구간으로 계산한다`() {
        val split = listOf(line("18:00", "19:00", MONDAY), line("19:00", "20:00", MONDAY))
        val whole = listOf(line("18:00", "20:00", MONDAY))

        assertThat(startsOn(firstMonday, split, policy(60))).containsExactly("18:00", "18:30", "19:00")
        assertThat(monthly(split, policy(60))).isEqualTo(monthly(whole, policy(60)))
        assertThat(startsOn(firstMonday, split, policy(120))).containsExactly("18:00")
    }

    @Test
    fun `떨어져 있는 줄은 이어 붙이지 않는다`() {
        val lines = listOf(line("18:00", "19:00", MONDAY), line("19:30", "20:30", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("18:00", "19:30")
        assertThat(startsOn(firstMonday, lines, policy(90))).isEmpty()
    }

    @Test
    fun `시각이 맞닿아 보여도 요일이 다른 줄은 이어 붙이지 않는다`() {
        val lines = listOf(line("18:00", "19:00", MONDAY), line("19:00", "20:00", TUESDAY))

        assertThat(startsOn(firstMonday, lines, policy(90))).isEmpty()
        assertThat(startsOn(firstMonday.plusDays(1), lines, policy(90))).isEmpty()
        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("18:00")
        assertThat(startsOn(firstMonday.plusDays(1), lines, policy(60))).containsExactly("19:00")
    }

    @Test
    fun `한 달의 모든 날짜를 날짜순으로 돌려주고 요일별 줄을 각 날짜에 적용한다`() {
        val lines = listOf(line("10:00", "11:00", MONDAY, WEDNESDAY), line("20:00", "21:30", MONDAY))

        val result = monthly(lines, policy(60))

        assertThat(result.map { it.date }).isEqualTo((1..31).map { LocalDate.of(2027, 1, it) })
        result.forEach { day ->
            val expected =
                when (day.date.dayOfWeek) {
                    MONDAY -> listOf("10:00", "20:00", "20:30")
                    WEDNESDAY -> listOf("10:00")
                    else -> emptyList()
                }
            assertThat(starts(day)).describedAs("${day.date}").isEqualTo(expected)
            assertThat(day.isAvailable).describedAs("${day.date}").isEqualTo(expected.isNotEmpty())
        }
        assertThat(result.filter { it.isAvailable }.map { it.date.dayOfMonth }).containsExactly(4, 6, 11, 13, 18, 20, 25, 27)
    }

    @Test
    fun `가능한 시간이 한 줄도 없으면 모든 날짜가 신청할 수 없는 날이다`() {
        val result = monthly(emptyList(), policy(60))

        assertThat(result).hasSize(31)
        assertThat(result).allMatch { !it.isAvailable && it.startTimes.isEmpty() }
    }

    @Test
    fun `현재 시각과 정확히 같은 시작 시각은 빼고 1ns 라도 뒤면 남긴다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))
        val boundary = kst("2027-01-04T18:30")

        assertThat(startsOn(firstMonday, lines, policy(60), now = boundary)).containsExactly("19:00", "19:30", "20:00")
        assertThat(startsOn(firstMonday, lines, policy(60), now = boundary.plusNanos(1)))
            .containsExactly("19:00", "19:30", "20:00")
        assertThat(startsOn(firstMonday, lines, policy(60), now = boundary.minusNanos(1)))
            .containsExactly("18:30", "19:00", "19:30", "20:00")
    }

    @Test
    fun `이미 지난 날짜에는 후보가 없고 오늘은 남은 시각만 준다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        val result = monthly(lines, policy(60), now = kst("2027-01-11T19:10"))

        assertThat(starts(dayOf(LocalDate.of(2027, 1, 4), result))).isEmpty()
        assertThat(dayOf(LocalDate.of(2027, 1, 4), result).isAvailable).isFalse()
        assertThat(starts(dayOf(LocalDate.of(2027, 1, 11), result))).containsExactly("19:30", "20:00")
        assertThat(starts(dayOf(LocalDate.of(2027, 1, 18), result))).containsExactly("18:00", "18:30", "19:00", "19:30", "20:00")
    }

    @Test
    fun `그 달이 통째로 지났으면 날짜는 모두 돌려주되 후보는 없다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        val result = monthly(lines, policy(60), now = kst("2027-02-01T00:00"))

        assertThat(result).hasSize(31)
        assertThat(result).allMatch { !it.isAvailable }
    }

    @Test
    fun `요일과 지난 시각은 UTC 가 아니라 KST 로 판단한다`() {
        // 월요일 00:00 KST 는 UTC 로 일요일 15:00 이다.
        val lines = listOf(line("00:00", "01:00", MONDAY))
        val mondayMidnight = Instant.parse("2027-01-03T15:00:00Z")

        val before = monthly(lines, policy(60), now = mondayMidnight.minusSeconds(1))
        val atSameTime = monthly(lines, policy(60), now = mondayMidnight)

        assertThat(before.filter { it.isAvailable }.map { it.date.dayOfMonth }).containsExactly(4, 11, 18, 25)
        assertThat(starts(dayOf(firstMonday, before))).containsExactly("00:00")
        assertThat(atSameTime.filter { it.isAvailable }.map { it.date.dayOfMonth }).containsExactly(11, 18, 25)
    }

    @Test
    fun `점유 구간과 맞닿기만 한 후보는 남고 조금이라도 겹치는 후보는 빠진다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))
        val occupied = listOf(occupied("2027-01-04T19:00", "2027-01-04T20:00"))

        val result = monthly(lines, policy(60), occupied = occupied)

        // 18:00 ~ 19:00 은 점유 시작에, 20:00 ~ 21:00 은 점유 끝에 맞닿는다.
        assertThat(starts(dayOf(firstMonday, result))).containsExactly("18:00", "20:00")
        assertThat(starts(dayOf(LocalDate.of(2027, 1, 11), result))).containsExactly("18:00", "18:30", "19:00", "19:30", "20:00")
    }

    @Test
    fun `격자에 맞지 않는 점유가 일부만 걸쳐도 그 후보는 빠진다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))
        val occupied = listOf(occupied("2027-01-04T19:15", "2027-01-04T19:45"))

        assertThat(startsOn(firstMonday, lines, policy(30), occupied = occupied))
            .containsExactly("18:00", "18:30", "20:00", "20:30")
        assertThat(startsOn(firstMonday, lines, policy(60), occupied = occupied)).containsExactly("18:00", "20:00")
    }

    @Test
    fun `점유가 가능한 시간을 전부 덮은 날은 신청할 수 없고 다른 주는 그대로다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        listOf(
            occupied("2027-01-04T18:00", "2027-01-04T21:00"),
            occupied("2027-01-04T17:00", "2027-01-04T22:00"),
        ).forEach { cover ->
            val result = monthly(lines, policy(30), occupied = listOf(cover))

            assertThat(dayOf(firstMonday, result).isAvailable).describedAs("$cover").isFalse()
            assertThat(dayOf(firstMonday, result).startTimes).isEmpty()
            assertThat(dayOf(LocalDate.of(2027, 1, 11), result).isAvailable).isTrue()
        }
    }

    @Test
    fun `점유 사이에 남은 틈이 소요 시간보다 짧으면 신청할 수 없다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))
        val occupied =
            listOf(
                occupied("2027-01-04T18:30", "2027-01-04T19:00"),
                occupied("2027-01-04T19:30", "2027-01-04T20:00"),
                occupied("2027-01-04T20:30", "2027-01-04T21:00"),
            )

        assertThat(dayOf(firstMonday, monthly(lines, policy(60), occupied = occupied)).isAvailable).isFalse()
        assertThat(startsOn(firstMonday, lines, policy(30), occupied = occupied)).containsExactly("18:00", "19:00", "20:00")
    }

    @Test
    fun `24시에 끝나는 줄은 그날의 끝까지 채우는 시각까지만 후보다`() {
        val lines = listOf(line("22:00", "24:00", MONDAY))

        assertThat(startsOn(firstMonday, lines, policy(30))).containsExactly("22:00", "22:30", "23:00", "23:30")
        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("22:00", "22:30", "23:00")
        assertThat(startsOn(firstMonday, lines, policy(90))).containsExactly("22:00", "22:30")
        assertThat(startsOn(firstMonday.plusDays(1), lines, policy(30))).isEmpty()
    }

    @Test
    fun `24시에 끝나는 줄과 다음 날 0시에 시작하는 줄은 이어 붙이지 않아 자정을 넘는 약속은 후보가 아니다`() {
        // 자정을 넘기는 약속을 허용할지는 기획 확인이 필요하다. 지금은 약속이 시작한 KST 날짜 안에서 끝나야 한다.
        val lines = listOf(line("23:00", "24:00", MONDAY), line("00:00", "01:00", TUESDAY))
        val tuesday = firstMonday.plusDays(1)

        // 23:00 에 시작해 정확히 24:00 에 끝나는 약속은 후보다. 23:30 에 시작해 00:30 에 끝나는 약속은 아니다.
        assertThat(startsOn(firstMonday, lines, policy(60))).containsExactly("23:00")
        assertThat(startsOn(tuesday, lines, policy(60))).containsExactly("00:00")
        assertThat(startsOn(firstMonday, lines, policy(30))).containsExactly("23:00", "23:30")
        assertThat(startsOn(tuesday, lines, policy(30))).containsExactly("00:00", "00:30")
        assertThat(startsOn(firstMonday, lines, policy(90))).isEmpty()
        assertThat(startsOn(tuesday, lines, policy(90))).isEmpty()
    }

    @Test
    fun `전날 23시부터 24시까지의 점유는 다음 날 0시 후보를 막지 않는다`() {
        val lines = listOf(line("23:00", "24:00", MONDAY), line("00:00", "01:00", TUESDAY))
        val occupied = listOf(occupied("2027-01-04T23:00", "2027-01-05T00:00"))

        val result = monthly(lines, policy(60), occupied = occupied)

        assertThat(starts(dayOf(firstMonday, result))).isEmpty()
        assertThat(starts(dayOf(firstMonday.plusDays(1), result))).containsExactly("00:00")
    }

    @Test
    fun `다음 날 0시에 시작하는 점유는 24시에 끝나는 후보를 막지 않는다`() {
        val lines = listOf(line("23:00", "24:00", MONDAY), line("00:00", "01:00", TUESDAY))
        val occupied = listOf(occupied("2027-01-05T00:00", "2027-01-05T01:00"))

        val result = monthly(lines, policy(60), occupied = occupied)

        assertThat(starts(dayOf(firstMonday, result))).containsExactly("23:00")
        assertThat(starts(dayOf(firstMonday.plusDays(1), result))).isEmpty()
    }

    @Test
    fun `월초 0시 후보는 전달 말일 밤의 점유에 막히지 않는다`() {
        val lines = listOf(line("00:00", "01:00", FRIDAY))
        val occupied = listOf(occupied("2026-12-31T23:00", "2027-01-01T00:00"))

        val result = monthly(lines, policy(60), occupied = occupied)

        assertThat(result.first().date).isEqualTo(LocalDate.of(2027, 1, 1))
        assertThat(starts(result.first())).containsExactly("00:00")
    }

    @Test
    fun `말일 밤 후보는 다음 달 1일의 줄이나 점유와 무관하게 말일 안에서만 정한다`() {
        val sundayNight = line("23:00", "24:00", SUNDAY)
        val mondayDawn = line("00:00", "01:00", MONDAY)
        val lastDay = LocalDate.of(2027, 1, 31)
        val nextMonthFirstHour = listOf(occupied("2027-02-01T00:00", "2027-02-01T01:00"))

        // 다음 달 1일 0시 점유는 24시에 끝나는 후보와 맞닿을 뿐이다.
        assertThat(startsOn(lastDay, listOf(sundayNight), policy(60), occupied = nextMonthFirstHour)).containsExactly("23:00")
        // 다음 달 1일 0시에 시작하는 줄이 있어도 달을 넘는 23:30 후보는 생기지 않는다.
        assertThat(startsOn(lastDay, listOf(sundayNight, mondayDawn), policy(60))).containsExactly("23:00")
        assertThat(startsOn(lastDay, listOf(sundayNight, mondayDawn), policy(60), occupied = nextMonthFirstHour))
            .containsExactly("23:00")
        assertThat(startsOn(lastDay, listOf(sundayNight, mondayDawn), policy(30))).containsExactly("23:00", "23:30")

        val result = monthly(listOf(sundayNight, mondayDawn), policy(60))
        assertThat(result.last().date).isEqualTo(lastDay)
        assertThat(result).hasSize(31)
    }

    @Test
    fun `30분 단위가 아닌 소요 시간과 전달 말일에 시작해 월초 자정을 살짝 넘는 점유도 월 계산과 단건 검증이 똑같이 반영한다`() {
        // 45분은 테스트 입력일 뿐이다. 1월 1일은 금요일이다.
        val lines = listOf(line("00:00", "02:00", FRIDAY))
        val newYear = LocalDate.of(2027, 1, 1)
        val justOverMidnight = CoffeeChatTimeInterval(kst("2026-12-31T23:45"), kst("2027-01-01T00:00").plusNanos(1))
        val endsAtMidnight = occupied("2026-12-31T23:45", "2027-01-01T00:00")

        fun selectable(
            startAt: String,
            occupied: CoffeeChatTimeInterval,
        ) = calculator.isSelectableStart(lines, kst(startAt), longBefore, listOf(occupied), policy(45))

        // 00:00 ~ 00:45 는 자정을 1ns 넘긴 점유와 겹친다. 01:30 ~ 02:15 는 줄을 넘는다.
        val overlapped = monthly(lines, policy(45), occupied = listOf(justOverMidnight))
        assertThat(starts(dayOf(newYear, overlapped))).containsExactly("00:30", "01:00")
        assertThat(starts(dayOf(newYear.plusDays(7), overlapped))).containsExactly("00:00", "00:30", "01:00")
        assertThat(selectable("2027-01-01T00:00", justOverMidnight)).isFalse()
        assertThat(selectable("2027-01-01T00:30", justOverMidnight)).isTrue()
        assertThat(selectable("2027-01-01T01:00", justOverMidnight)).isTrue()
        assertThat(selectable("2027-01-01T01:30", justOverMidnight)).isFalse()
        assertThat(selectable("2027-01-08T00:00", justOverMidnight)).isTrue()

        // 정확히 자정에 끝나는 점유는 그 달과 맞닿을 뿐이라 00:00 후보를 막지 않는다.
        val touching = monthly(lines, policy(45), occupied = listOf(endsAtMidnight))
        assertThat(starts(dayOf(newYear, touching))).containsExactly("00:00", "00:30", "01:00")
        assertThat(selectable("2027-01-01T00:00", endsAtMidnight)).isTrue()
    }

    @Test
    fun `30분 단위가 아닌 소요 시간도 그날의 끝을 넘지 않는 시각까지만 후보다`() {
        val lines = listOf(line("22:00", "24:00", SUNDAY))
        val lastDay = LocalDate.of(2027, 1, 31)

        // 23:00 ~ 23:45 는 들어가고 23:30 ~ 00:15 는 날짜를 넘는다.
        assertThat(startsOn(lastDay, lines, policy(45))).containsExactly("22:00", "22:30", "23:00")
        assertThat(calculator.isSelectableStart(lines, kst("2027-01-31T23:00"), longBefore, emptyList(), policy(45))).isTrue()
        assertThat(calculator.isSelectableStart(lines, kst("2027-01-31T23:30"), longBefore, emptyList(), policy(45))).isFalse()
    }

    @Test
    fun `윤년 2월은 29일까지 평년 2월은 28일까지 계산한다`() {
        val lines = listOf(line("23:00", "24:00", TUESDAY), line("00:00", "01:00", WEDNESDAY))

        val leap = monthly(lines, policy(60), month = YearMonth.of(2028, 2))
        val common = monthly(lines, policy(60), month = YearMonth.of(2027, 2))

        assertThat(leap).hasSize(29)
        assertThat(leap.last().date).isEqualTo(LocalDate.of(2028, 2, 29))
        // 2월 29일 화요일 밤 후보는 3월 1일 수요일 줄로 넘어가지 않는다.
        assertThat(starts(leap.last())).containsExactly("23:00")
        assertThat(common).hasSize(28)
        assertThat(common.last().date).isEqualTo(LocalDate.of(2027, 2, 28))
    }

    @Test
    fun `줄 순서가 뒤섞이고 저장된 줄끼리 겹쳐 있어도 후보는 이른 순서로 한 번씩만 나온다`() {
        // 겹친 줄은 입력 검증을 통과할 수 없어 저장소 복원 경로로만 만든다.
        val lines =
            listOf(
                CoffeeChatAvailableTime.restore(setOf(MONDAY), minute("19:00"), minute("21:00"), null),
                CoffeeChatAvailableTime.restore(setOf(MONDAY), minute("18:00"), minute("20:00"), null),
                line("09:00", "10:00", MONDAY),
            )

        val result = monthly(lines, policy(60))

        assertThat(starts(dayOf(firstMonday, result))).containsExactly("09:00", "18:00", "18:30", "19:00", "19:30", "20:00")
        result.forEach { day ->
            assertThat(day.startTimes).isSorted()
            assertThat(day.startTimes).doesNotHaveDuplicates()
        }
    }

    @Test
    fun `단건 검증은 격자 위의 후보 시각에만 통과한다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        fun selectable(
            startAt: String,
            policy: CoffeeChatSlotPolicy = policy(60),
            now: Instant = longBefore,
        ) = calculator.isSelectableStart(lines, kst(startAt), now, emptyList(), policy)

        assertThat(selectable("2027-01-04T18:00")).isTrue()
        assertThat(selectable("2027-01-04T20:00")).isTrue()
        assertThat(selectable("2027-01-04T20:30")).describedAs("소요 시간이 구간을 넘는다").isFalse()
        assertThat(selectable("2027-01-04T17:30")).describedAs("가능한 시간 밖").isFalse()
        assertThat(selectable("2027-01-05T18:00")).describedAs("가능한 시간이 없는 요일").isFalse()
        assertThat(selectable("2027-01-04T18:15")).describedAs("격자 밖의 분").isFalse()
        assertThat(selectable("2027-01-04T18:00:01")).describedAs("초가 붙은 시각").isFalse()
        assertThat(selectable("2027-01-04T18:00:00.000000001")).describedAs("나노초가 붙은 시각").isFalse()
        assertThat(selectable("2027-01-04T18:30", policy = policy(60, selectionIntervalMinutes = 60)))
            .describedAs("60분 간격의 격자 밖")
            .isFalse()
        assertThat(selectable("2027-01-04T19:00", policy = policy(60, selectionIntervalMinutes = 60))).isTrue()
        assertThat(selectable("2027-01-04T18:00", now = kst("2027-01-04T18:00"))).describedAs("현재 시각과 같다").isFalse()
        assertThat(selectable("2027-01-04T18:00", now = kst("2027-01-04T18:00").minusNanos(1))).isTrue()
    }

    @Test
    fun `단건 검증은 절대 시각을 받아 KST 날짜와 시각으로 바꿔 판단한다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))

        fun selectable(startAt: String) = calculator.isSelectableStart(lines, Instant.parse(startAt), longBefore, emptyList(), policy(60))

        // 월요일 18:00 KST 는 UTC 로 같은 날 09:00 이다.
        assertThat(selectable("2027-01-04T09:00:00Z")).isTrue()
        assertThat(selectable("2027-01-04T09:00:00.000000001Z")).isFalse()
        // UTC 로 월요일 18:00 인 시각은 KST 로 화요일 03:00 이다.
        assertThat(selectable("2027-01-04T18:00:00Z")).isFalse()
        // UTC 로는 일요일이어도 KST 로 월요일이면 월요일 줄을 쓴다.
        assertThat(calculator.isSelectableStart(listOf(line("00:00", "01:00", MONDAY)), Instant.parse("2027-01-03T15:00:00Z"), longBefore, emptyList(), policy(60))).isTrue()
    }

    @Test
    fun `단건 검증은 점유와 맞닿은 시각은 통과시키고 겹치는 시각은 거절한다`() {
        val lines = listOf(line("18:00", "21:00", MONDAY))
        val occupied = listOf(occupied("2027-01-04T19:00", "2027-01-04T20:00"))

        fun selectable(startAt: String) = calculator.isSelectableStart(lines, kst(startAt), longBefore, occupied, policy(60))

        assertThat(selectable("2027-01-04T18:00")).isTrue()
        assertThat(selectable("2027-01-04T18:30")).isFalse()
        assertThat(selectable("2027-01-04T19:00")).isFalse()
        assertThat(selectable("2027-01-04T19:30")).isFalse()
        assertThat(selectable("2027-01-04T20:00")).isTrue()
    }

    @Test
    fun `월 계산이 내놓은 시각은 모두 단건 검증을 통과하고 그 밖의 30분 격자 시각은 하나도 통과하지 못한다`() {
        forEachScenarioPolicy { policy ->
            val result = monthly(SCENARIO_LINES, policy, now = SCENARIO_NOW, occupied = SCENARIO_OCCUPIED)
            var candidates = 0
            var rejected = 0

            result.forEach { day ->
                HALF_HOUR_GRID.forEach { minuteOfDay ->
                    val startAt = day.date.atStartOfDay().plusMinutes(minuteOfDay.toLong())
                    val inMonthly = startAt.toLocalTime() in day.startTimes

                    assertThat(
                        calculator.isSelectableStart(SCENARIO_LINES, startAt.atZone(KST).toInstant(), SCENARIO_NOW, SCENARIO_OCCUPIED, policy),
                    ).describedAs("$policy $startAt").isEqualTo(inMonthly)
                    if (inMonthly) candidates++ else rejected++
                }
            }

            // 후보는 모두 30분 격자 위에 있으므로 위에서 센 수가 월 계산 결과 전체와 같아야 한다.
            assertThat(candidates).describedAs("$policy").isEqualTo(result.sumOf { it.startTimes.size })
            assertThat(candidates).describedAs("$policy 후보가 있는 시나리오인지").isPositive()
            assertThat(rejected).describedAs("$policy 거절되는 시각이 있는 시나리오인지").isPositive()
        }
    }

    @Test
    fun `월 계산 결과는 줄과 점유를 분 단위로 직접 대조한 결과와 같다`() {
        forEachScenarioPolicy { policy ->
            val result = monthly(SCENARIO_LINES, policy, now = SCENARIO_NOW, occupied = SCENARIO_OCCUPIED)

            result.forEach { day ->
                val expected =
                    HALF_HOUR_GRID
                        .filter { expectedByMinute(day.date, it, policy) }
                        .map { day.date.atStartOfDay().plusMinutes(it.toLong()).toLocalTime() }
                assertThat(day.startTimes).describedAs("$policy ${day.date}").isEqualTo(expected)
            }
        }
    }

    /** 계산기와 다른 방식의 대조용 판정: 약속이 차지하는 모든 분이 시작한 날짜의 어떤 줄 안에 있고 어떤 점유에도 들지 않아야 한다. */
    private fun expectedByMinute(
        date: LocalDate,
        minuteOfDay: Int,
        policy: CoffeeChatSlotPolicy,
    ): Boolean {
        if (minuteOfDay % policy.selectionIntervalMinutes != 0) return false
        val start = date.atStartOfDay().plusMinutes(minuteOfDay.toLong())
        if (!start.atZone(KST).toInstant().isAfter(SCENARIO_NOW)) return false
        return (0 until policy.durationMinutes).all { offset ->
            val at = start.plusMinutes(offset.toLong())
            val minute = at.hour * 60 + at.minute
            val instant = at.atZone(KST).toInstant()
            at.toLocalDate() == date &&
                SCENARIO_LINES.any { at.dayOfWeek in it.daysOfWeek && minute >= it.startMinute && minute < it.endMinute } &&
                SCENARIO_OCCUPIED.none { !instant.isBefore(it.startAt) && instant.isBefore(it.endAt) }
        }
    }

    private fun forEachScenarioPolicy(block: (CoffeeChatSlotPolicy) -> Unit) {
        listOf(30, 60).forEach { interval ->
            listOf(30, 60, 90).forEach { duration -> block(policy(duration, selectionIntervalMinutes = interval)) }
        }
    }

    private fun monthly(
        lines: List<CoffeeChatAvailableTime>,
        policy: CoffeeChatSlotPolicy,
        month: YearMonth = january,
        now: Instant = longBefore,
        occupied: List<CoffeeChatTimeInterval> = emptyList(),
    ): List<CoffeeChatDailyAvailability> = calculator.monthlyAvailability(lines, month, now, occupied, policy)

    private fun startsOn(
        date: LocalDate,
        lines: List<CoffeeChatAvailableTime>,
        policy: CoffeeChatSlotPolicy,
        now: Instant = longBefore,
        occupied: List<CoffeeChatTimeInterval> = emptyList(),
    ): List<String> = starts(dayOf(date, monthly(lines, policy, YearMonth.from(date), now, occupied)))

    private fun dayOf(
        date: LocalDate,
        result: List<CoffeeChatDailyAvailability>,
    ): CoffeeChatDailyAvailability = result.single { it.date == date }

    private fun starts(day: CoffeeChatDailyAvailability): List<String> = day.startTimes.map { it.toString() }

    companion object {
        private val KST = ZoneId.of("Asia/Seoul")
        private val HALF_HOUR_GRID = 0 until 24 * 60 step 30

        /** 여러 요일 줄, 같은 날 맞닿은 줄, 떨어진 줄, 자정을 사이에 두고 맞닿은 줄, 월초·월말에 걸리는 줄을 섞었다. */
        private val SCENARIO_LINES =
            listOf(
                line("18:00", "21:00", MONDAY, WEDNESDAY),
                line("21:00", "22:30", MONDAY),
                line("09:00", "10:00", SATURDAY),
                line("13:30", "15:00", SATURDAY),
                line("22:00", "24:00", SUNDAY),
                line("00:00", "01:30", MONDAY),
                line("23:00", "24:00", FRIDAY),
            )

        /** 모두 분 단위 경계다. 맞닿는 점유, 격자 밖 점유, 하루를 덮는 점유, 자정·월말에 걸리는 점유를 섞었다. */
        private val SCENARIO_OCCUPIED =
            listOf(
                occupied("2027-01-06T19:00", "2027-01-06T20:00"),
                occupied("2027-01-11T18:15", "2027-01-11T18:45"),
                occupied("2027-01-18T00:00", "2027-01-18T01:00"),
                occupied("2027-01-25T17:00", "2027-01-25T23:00"),
                occupied("2027-01-30T09:30", "2027-01-30T14:00"),
                occupied("2027-02-01T00:00", "2027-02-01T00:30"),
            )

        /** 첫 월요일 저녁 한가운데. 지난 날짜, 오늘의 지난 시각, 정확히 같은 시각이 모두 생긴다. */
        private val SCENARIO_NOW = kst("2027-01-04T19:00")

        private fun line(
            start: String,
            end: String,
            vararg days: DayOfWeek,
        ): CoffeeChatAvailableTime = CoffeeChatAvailableTime.of(days.toSet(), minute(start), minute(end), null)

        private fun minute(clock: String): Int = clock.substringBefore(":").toInt() * 60 + clock.substringAfter(":").toInt()

        private fun kst(localDateTime: String): Instant = LocalDateTime.parse(localDateTime).atZone(KST).toInstant()

        private fun occupied(
            start: String,
            end: String,
        ) = CoffeeChatTimeInterval(kst(start), kst(end))

        private fun policy(
            durationMinutes: Int,
            selectionIntervalMinutes: Int = 30,
        ) = CoffeeChatSlotPolicy(selectionIntervalMinutes = selectionIntervalMinutes, durationMinutes = durationMinutes)
    }
}
