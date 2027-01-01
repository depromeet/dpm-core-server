package core.domain.coffeeChat.schedule.vo

import java.time.LocalDate
import java.time.LocalTime

/**
 * 하루치 신청 가능 여부. [date] 와 [startTimes] 는 KST 날짜와 벽시계 시각이다.
 * [startTimes] 는 그날 시작할 수 있는 시각을 이른 순서로 담고 같은 시각을 두 번 담지 않는다.
 */
data class CoffeeChatDailyAvailability(
    val date: LocalDate,
    val startTimes: List<LocalTime>,
) {
    /** 그날 시작할 수 있는 시각이 하나라도 있으면 true. */
    val isAvailable: Boolean
        get() = startTimes.isNotEmpty()
}
