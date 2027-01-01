package core.domain.coffeeChat.schedule.vo

import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime

/**
 * 신청 가능한 시작 시각을 계산할 때 쓰는 두 값. 서로 다른 값이라 따로 받는다.
 *
 * - [selectionIntervalMinutes]: 시작 시각을 고르는 간격. 30 이면 18:00, 18:30, 19:00 … 을 고를 수 있다는 뜻일 뿐,
 *   약속이 30분 걸린다는 뜻이 아니다.
 * - [durationMinutes]: 약속 한 건이 차지하는 시간.
 *
 * 소요 시간은 기획에서 아직 정해지지 않았다(고정값인지 신청자가 고르는지 포함). 그래서 기본값을 두지 않고 호출하는 쪽이 반드시 넘긴다.
 *
 * 검증 범위는 기획 값이 아니라 계산이 성립하기 위한 기술적 조건이다.
 * - 선택 간격은 가능한 시간 줄의 단위([CoffeeChatAvailableTime.MINUTE_UNIT])의 배수이고 하루를 넘지 않는다.
 * - 소요 시간은 1분 이상이고 하루를 넘지 않는다. 하루를 넘는 값은 오입력으로 본다.
 */
data class CoffeeChatSlotPolicy(
    val selectionIntervalMinutes: Int,
    val durationMinutes: Int,
) {
    init {
        require(
            selectionIntervalMinutes in 1..CoffeeChatAvailableTime.MINUTES_PER_DAY &&
                selectionIntervalMinutes % CoffeeChatAvailableTime.MINUTE_UNIT == 0,
        ) { "시작 시각 선택 간격은 ${CoffeeChatAvailableTime.MINUTE_UNIT}분의 배수여야 합니다: $selectionIntervalMinutes" }
        require(durationMinutes in 1..CoffeeChatAvailableTime.MINUTES_PER_DAY) {
            "약속 소요 시간은 1분 이상 하루 이하여야 합니다: $durationMinutes"
        }
    }

    /**
     * 하루 안에서 시작 시각으로 고를 수 있는 분(자정 기준)의 격자. 00:00 부터 선택 간격마다 하나씩이다.
     *
     * 격자를 가능한 시간 줄의 시작이 아니라 자정에 맞춘 것은 임의로 고른 기준이다. 간격이 30분이면 두 기준의 결과가 같다.
     * 간격이 30분보다 커지면(예: 60분 간격에 18:30 시작 줄) 결과가 달라지므로 그때 기획 확인이 필요하다.
     */
    fun startMinuteGrid(): IntProgression =
        0 until CoffeeChatAvailableTime.MINUTES_PER_DAY step selectionIntervalMinutes
}
