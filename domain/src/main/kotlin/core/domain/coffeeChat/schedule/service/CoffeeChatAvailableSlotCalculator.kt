package core.domain.coffeeChat.schedule.service

import core.domain.coffeeChat.schedule.vo.CoffeeChatDailyAvailability
import core.domain.coffeeChat.schedule.vo.CoffeeChatSlotPolicy
import core.domain.coffeeChat.schedule.vo.CoffeeChatTimeInterval
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * 주간 가능한 시간에서 지난 시각과 이미 찬 시간을 빼고 신청할 수 있는 시작 시각을 구한다.
 * 저장소·시계·프레임워크를 쓰지 않는 계산이다. 현재 시각과 점유 구간, 소요 시간은 모두 호출하는 쪽이 넘긴다.
 * 커피챗을 열어 두었는지와 신청 자격은 여기서 보지 않는다.
 *
 * 시작 시각 하나가 후보가 되는 조건은 네 가지이고, 월 단위 계산과 단건 검증이 같은 판정을 쓴다.
 * 1. 시작 시각 선택 격자 위에 있다([CoffeeChatSlotPolicy.startMinuteGrid]).
 * 2. 시작부터 소요 시간만큼의 구간이 가능한 시간 안에 온전히 들어간다.
 * 3. 시작 시각이 현재 시각보다 뒤다. 현재 시각과 같은 시각은 후보가 아니다.
 * 4. 점유 구간 어느 것과도 겹치지 않는다([CoffeeChatTimeInterval.overlaps]). 맞닿기만 한 구간은 막지 않는다.
 *
 * 2번은 기획에서 확정한 규칙이 아니다. "가능한 시간이 18 ~ 21시일 때 마지막으로 신청할 수 있는 시작 시각"이 아직 정해지지 않아,
 * 소요 시간이 정해지면 따라오는 가장 단순한 규칙(구간 포함)만 구현했다. 답변에 따라 [SlotRule.fitsInAvailableTime] 이 바뀐다.
 * 이 규칙에서 가능한 시간은 줄 하나가 아니라 같은 KST 날짜의 줄들을 이어 붙인 것이다.
 * - 같은 요일에서 맞닿은 줄(18:00 ~ 19:00, 19:00 ~ 20:00)은 이어진 한 구간으로 본다. 설정이 맞닿은 줄을 겹침으로 보지 않고
 *   그대로 저장하므로, 줄을 어떻게 나눠 입력했는지에 따라 후보가 달라지지 않게 하기 위해서다.
 * - 약속은 시작한 KST 날짜 안에서 끝나야 한다. 24:00 에 끝나는 줄과 다음 날 00:00 에 시작하는 줄은 이어 붙이지 않는다.
 *   설정이 자정을 넘는 줄을 받지 않는 것과 같은 기준이다. 끝이 정확히 24:00 인 약속은 후보다.
 *   자정을 넘기는 약속을 허용할지도 정책 답변에 따라 바뀔 수 있는 지점이다.
 */
object CoffeeChatAvailableSlotCalculator {
    /** 요일과 날짜, 응답 시각의 기준 시간대. 서머타임이 없어 벽시계 분 계산과 절대 시각 계산이 어긋나지 않는다. */
    val ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    /**
     * [month] 의 모든 날짜에 대해 그날 시작할 수 있는 시각을 구한다. 결과는 1일부터 말일까지 날짜순이다.
     * 지난 날짜와 가능한 시간이 없는 요일도 빠뜨리지 않고 빈 후보로 돌려준다.
     *
     * [occupiedIntervals] 에 그 달과 무관한 구간이 섞여 있어도 된다. 그 달(1일 00:00 ~ 다음 달 1일 00:00 KST)과 겹치는
     * 점유만 골라 쓴다. 약속이 날짜를 넘지 않으므로 호출하는 쪽도 그 달과 겹치는 점유만 넘기면 충분하다.
     * 전달에 시작해 1일로 넘어오는 점유는 그 달과 겹치는 점유다.
     */
    fun monthlyAvailability(
        availableTimes: List<CoffeeChatAvailableTime>,
        month: YearMonth,
        now: Instant,
        occupiedIntervals: List<CoffeeChatTimeInterval>,
        policy: CoffeeChatSlotPolicy,
    ): List<CoffeeChatDailyAvailability> {
        val monthRange =
            CoffeeChatTimeInterval(
                startAt = month.atDay(1).atStartOfDay(ZONE).toInstant(),
                endAt = month.plusMonths(1).atDay(1).atStartOfDay(ZONE).toInstant(),
            )
        val rule = SlotRule(availableTimes, now, occupiedIntervals.filter { it.overlaps(monthRange) }, policy)
        return (1..month.lengthOfMonth()).map { dayOfMonth ->
            val date = month.atDay(dayOfMonth)
            CoffeeChatDailyAvailability(
                date = date,
                startTimes =
                    policy
                        .startMinuteGrid()
                        .filter { rule.isCandidate(date, it) }
                        .map { LocalTime.ofSecondOfDay(it * SECONDS_PER_MINUTE) },
            )
        }
    }

    /**
     * 시각 [startAt] 하나가 지금 신청할 수 있는 시작 시각인지 알려 준다.
     * 절대 시각으로 받아 여기서 KST 날짜와 시각으로 바꾼다. 호출하는 쪽이 시간대를 잘못 맞춰 다른 시각을 검사하는 일을 막는다.
     * [monthlyAvailability] 가 후보로 내놓는 시각과 정확히 같은 시각에만 true 다.
     * 초나 그보다 작은 단위가 붙은 시각은 격자 위에 있지 않으므로 false 다.
     */
    fun isSelectableStart(
        availableTimes: List<CoffeeChatAvailableTime>,
        startAt: Instant,
        now: Instant,
        occupiedIntervals: List<CoffeeChatTimeInterval>,
        policy: CoffeeChatSlotPolicy,
    ): Boolean {
        val kstStartAt = startAt.atZone(ZONE)
        if (kstStartAt.second != 0 || kstStartAt.nano != 0) return false
        return SlotRule(availableTimes, now, occupiedIntervals, policy)
            .isCandidate(kstStartAt.toLocalDate(), kstStartAt.hour * MINUTES_PER_HOUR + kstStartAt.minute)
    }

    /** 후보 판정 한 벌. 월 단위 계산과 단건 검증이 이 클래스만 거치므로 두 경로의 규칙이 갈라지지 않는다. */
    private class SlotRule(
        availableTimes: List<CoffeeChatAvailableTime>,
        private val now: Instant,
        private val occupiedIntervals: List<CoffeeChatTimeInterval>,
        private val policy: CoffeeChatSlotPolicy,
    ) {
        private val windowsByDay: Map<DayOfWeek, List<Window>> =
            DayOfWeek.values().associateWith { day -> mergedWindows(availableTimes.filter { day in it.daysOfWeek }) }

        /** [date] 의 자정부터 [startMinute] 분 뒤에 시작하는 약속을 신청할 수 있는지. */
        fun isCandidate(
            date: LocalDate,
            startMinute: Int,
        ): Boolean {
            if (startMinute !in policy.startMinuteGrid()) return false
            if (!fitsInAvailableTime(date, startMinute)) return false
            val startAt = date.atStartOfDay(ZONE).plusMinutes(startMinute.toLong()).toInstant()
            if (startAt <= now) return false
            val endAt = startAt.plus(Duration.ofMinutes(policy.durationMinutes.toLong()))
            val slot = CoffeeChatTimeInterval(startAt, endAt)
            return occupiedIntervals.none { it.overlaps(slot) }
        }

        /**
         * 시작부터 소요 시간만큼의 구간이 그날의 이어진 가능한 시간 하나 안에 온전히 들어가는지.
         * 구간의 끝은 24:00 을 넘지 않으므로 약속도 시작한 날짜 안에서 끝난다. 끝이 구간의 끝과 같은 약속은 들어간 것이다.
         * 기획에서 마지막 시작 시각 규칙이나 자정 넘김 허용 여부가 정해지면 바뀌는 곳이다(예: 구간의 끝 시각까지 시작을 허용).
         */
        private fun fitsInAvailableTime(
            date: LocalDate,
            startMinute: Int,
        ): Boolean =
            windowsByDay
                .getValue(date.dayOfWeek)
                .any { startMinute >= it.startMinute && startMinute + policy.durationMinutes <= it.endMinute }

        /** 한 요일의 줄들을 시작 시각순으로 늘어놓고 맞닿거나 겹친 줄을 한 구간으로 합친다. */
        private fun mergedWindows(lines: List<CoffeeChatAvailableTime>): List<Window> {
            val merged = mutableListOf<Window>()
            lines.sortedBy { it.startMinute }.forEach { line ->
                val last = merged.lastOrNull()
                if (last != null && line.startMinute <= last.endMinute) {
                    merged[merged.lastIndex] = Window(last.startMinute, maxOf(last.endMinute, line.endMinute))
                } else {
                    merged += Window(line.startMinute, line.endMinute)
                }
            }
            return merged
        }
    }

    /** 하루 안의 이어진 가능한 시간 `[startMinute, endMinute)`. 자정 기준 분이다. */
    private data class Window(
        val startMinute: Int,
        val endMinute: Int,
    )

    private const val MINUTES_PER_HOUR = 60
    private const val SECONDS_PER_MINUTE = 60L
}
