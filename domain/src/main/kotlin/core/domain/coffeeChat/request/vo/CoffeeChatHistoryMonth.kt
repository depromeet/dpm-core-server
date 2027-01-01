package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import java.time.Instant
import java.time.YearMonth

/**
 * 히스토리의 만남 기록을 나눠 보는 달. 한국 시간(KST) 달력의 한 달이다.
 * 약속 시작 시각이 [startInclusive] 이상 [endExclusive] 미만이면 이 달의 기록이다.
 * 12월 31일 23:30 KST 약속은 UTC 로는 같은 날 14:30 이지만 12월 기록이고, 1월 1일 00:00 KST 약속은 1월 기록이다.
 *
 * 받는 범위는 [MIN_YEAR]년 1월부터 [MAX_YEAR]년 12월까지다. DB 의 시각 컬럼(DATETIME)이 담을 수 있는 범위 안에서
 * 달의 양 끝을 비교하기 위한 기술적 제한이며 기획 값이 아니다.
 */
data class CoffeeChatHistoryMonth(
    val yearMonth: YearMonth,
) {
    init {
        require(yearMonth.year in MIN_YEAR..MAX_YEAR) { "history month is out of range" }
    }

    /** 이 달 1일 00:00 KST. */
    val startInclusive: Instant
        get() = yearMonth.atDay(1).atStartOfDay(CoffeeChatAvailableSlotCalculator.ZONE).toInstant()

    /** 다음 달 1일 00:00 KST. 이 시각은 이 달에 들어가지 않는다. */
    val endExclusive: Instant
        get() = yearMonth.plusMonths(1).atDay(1).atStartOfDay(CoffeeChatAvailableSlotCalculator.ZONE).toInstant()

    companion object {
        const val MIN_YEAR = 1970
        const val MAX_YEAR = 9998
        private val FORMAT = Regex("^([0-9]{4})-(0[1-9]|1[0-2])$")

        /** `YYYY-MM` 형식의 문자열을 읽는다. 형식이 다르거나 받는 범위 밖이면 null. */
        fun parseOrNull(value: String): CoffeeChatHistoryMonth? {
            val match = FORMAT.matchEntire(value) ?: return null
            val year = match.groupValues[1].toInt()
            if (year !in MIN_YEAR..MAX_YEAR) return null
            return CoffeeChatHistoryMonth(YearMonth.of(year, match.groupValues[2].toInt()))
        }
    }
}
