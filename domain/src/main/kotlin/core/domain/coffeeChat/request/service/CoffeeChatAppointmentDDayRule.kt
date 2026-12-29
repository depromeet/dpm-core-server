package core.domain.coffeeChat.request.service

import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 확정된 약속의 D-day 를 세는 규칙.
 *
 * 한국 시간(KST) 달력의 **날짜 차이**다. 남은 시간을 24시간 단위로 나누지 않는다.
 * - 약속이 오늘(KST)이면 0, 내일이면 1 이다.
 * - 23:59 KST 에 보는 다음 날 00:00 KST 약속은 1분 뒤여도 1 이고, 00:00 KST 에 보는 그날 23:30 KST 약속은 0 이다.
 * 예정된 약속(시작 시각이 아직 지나지 않은 약속)에서는 0 이상이다. 이미 시작한 약속에 대해서는 0 이하가 나온다.
 */
object CoffeeChatAppointmentDDayRule {
    /** [now] 의 KST 날짜에서 [startAt] 의 KST 날짜까지의 일수. */
    fun dDay(
        startAt: Instant,
        now: Instant,
    ): Int {
        val zone = CoffeeChatAvailableSlotCalculator.ZONE
        val today = now.atZone(zone).toLocalDate()
        val startDate = startAt.atZone(zone).toLocalDate()
        return Math.toIntExact(ChronoUnit.DAYS.between(today, startDate))
    }
}
