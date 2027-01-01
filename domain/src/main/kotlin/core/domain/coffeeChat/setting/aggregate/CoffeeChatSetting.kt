package core.domain.coffeeChat.setting.aggregate

import core.domain.coffeeChat.setting.exception.CoffeeChatAvailableTimeViolation
import core.domain.coffeeChat.setting.exception.CoffeeChatNotOpenableException
import core.domain.coffeeChat.setting.exception.InvalidCoffeeChatAvailableTimeException
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import java.time.DayOfWeek

/**
 * 회원 한 명이 한 기수에서 쓰는 커피챗 수신 설정. 열어두기 여부와 주간 가능한 시간 줄 목록을 함께 다룬다.
 *
 * 설정은 기수마다 따로다. 새 기수가 시작되면 이전 기수의 열림 상태와 가능한 시간은 넘어오지 않고 닫힘·빈 목록에서 시작한다.
 * 이전 기수의 설정은 지우지 않고 남겨 둔다.
 *
 * 불변식: 가능한 시간이 한 줄도 없으면 열려 있을 수 없다.
 * - 열기는 가능한 시간이 한 줄 이상일 때만 된다.
 * - 가능한 시간을 전부 지우면 함께 닫힌다.
 * 예약으로 빈자리가 잠시 없어지는 것은 이 설정과 무관하다. 등록한 줄이 남아 있으면 열림을 유지한다.
 */
class CoffeeChatSetting private constructor(
    val memberId: MemberId,
    val cohortId: CohortId,
    val isOpen: Boolean,
    val availableTimes: List<CoffeeChatAvailableTime>,
) {
    /** 열림 여부만 바꾼다. 가능한 시간 없이 열려고 하면 [CoffeeChatNotOpenableException]. */
    fun changeOpen(open: Boolean): CoffeeChatSetting {
        if (open && availableTimes.isEmpty()) throw CoffeeChatNotOpenableException()
        return CoffeeChatSetting(memberId, cohortId, open, availableTimes)
    }

    /**
     * 가능한 시간 줄 전체를 [times] 로 바꾼다.
     *
     * - [open] 이 null 이면 열림 여부를 유지하고, 값이 있으면 같은 변경에서 함께 반영한다(첫 시간 등록과 열기를 한 번에).
     * - [times] 가 비면 닫는다. 이때 열기를 함께 요청했다면 [CoffeeChatNotOpenableException].
     * - 줄이 너무 많거나 같은 요일에서 시간이 겹치면 [InvalidCoffeeChatAvailableTimeException].
     */
    fun replaceAvailableTimes(
        times: List<CoffeeChatAvailableTime>,
        open: Boolean? = null,
    ): AvailableTimesReplacement {
        if (times.size > MAX_AVAILABLE_TIMES) {
            throw InvalidCoffeeChatAvailableTimeException(CoffeeChatAvailableTimeViolation.TOO_MANY)
        }
        if (hasOverlap(times)) {
            throw InvalidCoffeeChatAvailableTimeException(CoffeeChatAvailableTimeViolation.OVERLAPPED)
        }
        if (times.isEmpty()) {
            if (open == true) throw CoffeeChatNotOpenableException()
            return AvailableTimesReplacement(
                setting = CoffeeChatSetting(memberId, cohortId, false, emptyList()),
                autoClosed = isOpen && open == null,
            )
        }
        return AvailableTimesReplacement(
            setting = CoffeeChatSetting(memberId, cohortId, open ?: isOpen, times.toList()),
            autoClosed = false,
        )
    }

    /**
     * [setting] 은 바꾼 뒤의 설정이다.
     * [autoClosed] 는 열려 있던 설정이 가능한 시간을 전부 지운 탓에 함께 닫혔는지를 알려 준다.
     */
    data class AvailableTimesReplacement(
        val setting: CoffeeChatSetting,
        val autoClosed: Boolean,
    )

    override fun toString(): String =
        "CoffeeChatSetting(memberId=$memberId, cohortId=$cohortId, isOpen=$isOpen, " +
            "availableTimes=${availableTimes.size})"

    companion object {
        /**
         * 겹치지 않는 줄을 만들 수 있는 산술적 최대 개수다(7개 요일 × 하루 48개 30분 칸, 마지막 칸은 23:30 ~ 24:00).
         * 이보다 많은 줄은 반드시 겹치므로 겹침 검사 전에 거른다. 기획에서 정한 개수 제한이 아니다.
         */
        const val MAX_AVAILABLE_TIMES =
            7 * (CoffeeChatAvailableTime.MINUTES_PER_DAY / CoffeeChatAvailableTime.MINUTE_UNIT)

        /** 이 기수에서 설정을 저장한 적이 없는 회원의 기본값: 닫힘, 가능한 시간 없음. */
        fun initial(
            memberId: MemberId,
            cohortId: CohortId,
        ): CoffeeChatSetting = CoffeeChatSetting(memberId, cohortId, false, emptyList())

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(
            memberId: MemberId,
            cohortId: CohortId,
            isOpen: Boolean,
            availableTimes: List<CoffeeChatAvailableTime>,
        ): CoffeeChatSetting = CoffeeChatSetting(memberId, cohortId, isOpen, availableTimes.toList())

        /** 요일별로 시작 시각 순으로 늘어놓고 이웃한 구간끼리만 비교한다. 반개구간이라 맞닿은 구간은 겹침이 아니다. */
        private fun hasOverlap(times: List<CoffeeChatAvailableTime>): Boolean =
            DayOfWeek.values().any { day ->
                times
                    .filter { day in it.daysOfWeek }
                    .sortedBy { it.startMinute }
                    .zipWithNext()
                    .any { (earlier, later) -> later.startMinute < earlier.endMinute }
            }
    }
}
