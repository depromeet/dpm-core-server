package core.domain.coffeeChat.request.service

import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import java.time.Instant

/**
 * 신청자가 제안한 일시(커피챗 시작 시각)를 서버가 다시 확인하는 규칙.
 *
 * 약속 한 건의 소요 시간과 신청할 수 있는 마지막 시작 시각은 기획에서 아직 정해지지 않았다.
 * 그래서 지금은 그 답이 무엇이든 틀리지 않는 것만 확인한다.
 * - 30분 단위인지([isOnGrid])
 * - 상대가 등록한 가능한 시간에서 명백히 벗어나지 않았는지([isWithinAvailableRange])
 * 소요 시간을 가정한 "끝까지 가능한 시간 안에 들어가는가"는 확인하지 않는다.
 * 이미 확정된 다른 일정과의 겹침은 이 규칙이 아니라 [CoffeeChatAppointmentConflictRule] 이 판정한다.
 *
 * 기획 답변이 오면 바꿀 곳은 [isWithinAvailableRange] 한 곳이다. 소요 시간이 정해지면 이 함수를
 * [CoffeeChatAvailableSlotCalculator.isSelectableStart] 호출로 바꾼다. 확정 일정 겹침 판정은 여기에 더하지 않고
 * [CoffeeChatAppointmentConflictRule] 만 고친다. 두 곳에 두면 신청과 수락의 기준이 갈린다.
 * 자정을 넘는 약속(전날 24:00 줄에 이어지는 다음 날 00:00 시작 포함)을 받을지도 그 답에 따라 같은 자리에서 정한다.
 * 지금은 받지 않는다. 호출하는 쪽(신청 생성)은 그대로 둔다.
 */
object CoffeeChatProposedTimeRule {
    private const val GRID_SECONDS = CoffeeChatAvailableTime.MINUTE_UNIT * 60L
    private const val SECONDS_PER_MINUTE = 60

    /**
     * 정각 또는 30분이고 초 아래가 0 인지. KST 는 UTC 와 9시간 차이라 UTC 기준으로 봐도 같은 격자다.
     */
    fun isOnGrid(instant: Instant): Boolean =
        instant.nano == 0 && Math.floorMod(instant.epochSecond, GRID_SECONDS) == 0L

    /**
     * [startAt] 이 KST 로 그 요일에 등록된 어떤 가능한 시간 줄의 시작과 끝 사이(양 끝 포함)에 있으면 true.
     *
     * 끝 시각까지 포함해서 넉넉하게 본다. 마지막으로 신청할 수 있는 시작 시각이 정해지지 않았으므로,
     * 어떤 답이 와도 허용될 수 없는 시각(그 요일의 모든 줄 밖)만 거른다.
     * 양 끝을 포함하므로 같은 요일의 맞닿은 두 줄은 따로 합치지 않아도 하나로 이어진 것과 결과가 같다.
     *
     * 후보가 속한 KST 요일의 줄만 본다. 24:00 에 끝나는 줄의 끝은 다음 날 00:00 과 같은 순간이지만,
     * 다음 날 00:00 시작은 다음 날 요일의 줄로만 판단하고 전날 줄에 닿았다는 이유로 받지 않는다.
     * 가능 시각 계산([CoffeeChatAvailableSlotCalculator])이 자정을 넘는 약속을 후보에서 빼는 것과 같은 기준이다.
     */
    fun isWithinAvailableRange(
        startAt: Instant,
        availableTimes: List<CoffeeChatAvailableTime>,
    ): Boolean {
        val local = startAt.atZone(CoffeeChatAvailableSlotCalculator.ZONE)
        val day = local.dayOfWeek
        val minute = local.toLocalTime().toSecondOfDay() / SECONDS_PER_MINUTE
        return availableTimes.any { line -> day in line.daysOfWeek && minute in line.startMinute..line.endMinute }
    }
}
