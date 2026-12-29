package core.domain.coffeeChat.schedule.vo

import java.time.Instant

/**
 * 절대 시각 반개구간 `[startAt, endAt)`.
 * 이미 확정된 약속이 차지한 시간(점유 구간)과 새로 잡으려는 약속의 시간을 같은 타입으로 다룬다.
 *
 * - 시각은 [Instant] 다. 두 약속이 겹치는지는 시간대와 무관하게 정해지고, 저장소의 다른 일정도 절대 시각으로 다루기 때문이다.
 *   KST 날짜·요일로 바꾸는 일은 계산하는 쪽이 맡는다.
 * - 시간만 담는다. 누구와의 약속인지, 어떤 내용인지는 담지 않는다.
 */
data class CoffeeChatTimeInterval(
    val startAt: Instant,
    val endAt: Instant,
) {
    init {
        require(startAt < endAt) { "구간의 시작은 끝보다 일러야 합니다: $this" }
    }

    /**
     * 두 구간이 한순간이라도 함께 차지하는 시간이 있으면 true.
     * 반개구간이라 한쪽의 끝과 다른 쪽의 시작이 맞닿기만 한 구간은 겹치지 않는다.
     * 신청 가능 시각 계산과 약속을 확정할 때의 충돌 검사가 이 판정 하나를 함께 쓴다.
     */
    fun overlaps(other: CoffeeChatTimeInterval): Boolean = startAt < other.endAt && other.startAt < endAt
}
