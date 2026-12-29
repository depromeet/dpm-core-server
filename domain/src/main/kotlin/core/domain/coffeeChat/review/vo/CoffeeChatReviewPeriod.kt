package core.domain.coffeeChat.review.vo

import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import java.time.Instant

/**
 * 확정된 약속 한 건의 후기 작성 기간. 기간의 계산과 판정은 이 객체 한 곳에만 둔다.
 *
 * 약속 일시의 KST 날짜를 D 라 할 때 D+1일 00:00 KST 부터 D+3일 00:00 KST 직전까지다(KST 달력으로 이틀).
 * 약속이 그날 몇 시였는지는 보지 않는다. 23:30 KST 의 약속과 00:00 KST 의 약속은 날짜가 달라 기간도 하루 다르다.
 * [opensAt] 은 기간에 들어가고 [closesAt] 은 들어가지 않는다.
 *
 * 작성 요청, 작성 상태 조회가 모두 이 판정을 쓴다. 알림이나 딥링크로 늦게 들어온 요청도 같은 판정으로 다시 거른다.
 */
class CoffeeChatReviewPeriod private constructor(
    /** 작성할 수 있게 되는 시각(포함). */
    val opensAt: Instant,
    /** 작성 기한(이 시각부터는 작성할 수 없다). */
    val closesAt: Instant,
) {
    /** [now] 가 아직 작성 기간 전인지. */
    fun hasNotOpenedAt(now: Instant): Boolean = now.isBefore(opensAt)

    /** [now] 에 작성할 수 있는지. */
    fun isOpenAt(now: Instant): Boolean = !hasNotOpenedAt(now) && !hasClosedAt(now)

    /** [now] 에 작성 기한이 지났는지. */
    fun hasClosedAt(now: Instant): Boolean = !now.isBefore(closesAt)

    override fun toString(): String = "CoffeeChatReviewPeriod(opensAt=$opensAt, closesAt=$closesAt)"

    companion object {
        /** 약속 날 며칠 뒤부터 쓸 수 있는지. 1 이면 약속 다음 날이다. */
        const val OPENS_AFTER_DAYS = 1L

        /** 쓸 수 있는 날 수(KST 달력 기준). */
        const val WRITABLE_DAYS = 2L

        /** 약속 시작 시각이 [confirmedStartAt] 인 약속의 작성 기간. */
        fun of(confirmedStartAt: Instant): CoffeeChatReviewPeriod {
            val zone = CoffeeChatAvailableSlotCalculator.ZONE
            val firstDay = confirmedStartAt.atZone(zone).toLocalDate().plusDays(OPENS_AFTER_DAYS)
            return CoffeeChatReviewPeriod(
                opensAt = firstDay.atStartOfDay(zone).toInstant(),
                closesAt = firstDay.plusDays(WRITABLE_DAYS).atStartOfDay(zone).toInstant(),
            )
        }

        /**
         * [now] 에 작성 기간이 이미 끝난 약속을 시작 시각으로 고르는 경계. 약속 시작 시각이 이 값보다 앞이면
         * `of(시작 시각).hasClosedAt(now)` 가 참이고, 같거나 뒤면 거짓이다.
         *
         * 저장소가 작성 기간이 끝난 약속만 한 번의 조회로 고를 때 쓴다. 약속마다 [of] 로 판정한 결과와 항상 같도록
         * 같은 상수와 같은 시간대로 계산한다. 작성 기한은 KST 날짜의 시작이므로, [now] 의 KST 날짜에서
         * 기한까지의 날 수를 거꾸로 센 날의 00:00 KST 가 경계다.
         */
        fun closedStartCutoffAt(now: Instant): Instant {
            val zone = CoffeeChatAvailableSlotCalculator.ZONE
            val today = now.atZone(zone).toLocalDate()
            return today.minusDays(OPENS_AFTER_DAYS + WRITABLE_DAYS - 1).atStartOfDay(zone).toInstant()
        }
    }
}
