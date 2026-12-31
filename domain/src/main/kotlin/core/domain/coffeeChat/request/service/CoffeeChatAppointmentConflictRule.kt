package core.domain.coffeeChat.request.service

import java.time.Instant

/**
 * 새로 확정하려는 약속이 이미 확정된 약속과 겹치는지 판정하는 규칙.
 * 수락 직전의 재검사와 신청 생성 때의 후보 일시 검사가 이 한 곳을 쓴다.
 *
 * 지금 규칙: **시작 시각이 같은 확정 약속이 있으면 충돌**이다.
 * 약속 한 건이 차지하는 시간(소요 시간)이 아직 정해지지 않아, 길이가 필요한 "구간 겹침"으로는 판정할 수 없기 때문이다.
 * 그래서 19:00 약속이 있는 회원이 19:30 약속을 또 확정하는 것은 지금은 막지 않는다.
 *
 * 소요 시간이 정해지면 바꿀 곳은 이 객체뿐이다.
 * - [searchRange] 를 `[startAt - 소요 시간, startAt + 소요 시간]` 으로 넓혀 겹칠 수 있는 약속을 모두 읽게 하고,
 * - [conflicts] 에서 각 시작 시각을 `CoffeeChatTimeInterval(시작, 시작 + 소요 시간)` 으로 바꿔
 *   `CoffeeChatTimeInterval.overlaps`(신청 가능 시각 계산과 같은 판정)로 비교한다.
 * 저장소는 [searchRange] 가 준 범위로만 읽고 겹침 여부를 스스로 판단하지 않는다.
 */
object CoffeeChatAppointmentConflictRule {
    /** [startAt] 에 시작하는 약속과 겹칠 수 있는 확정 약속의 시작 시각 범위(양 끝 포함). */
    fun searchRange(startAt: Instant): ClosedRange<Instant> = startAt..startAt

    /**
     * [startAt] 에 시작하는 약속이 [confirmedStartAts] 중 하나와 겹치는지.
     *
     * @param confirmedStartAts 두 참여자 중 한 명이라도 낀 확정 약속의 시작 시각. [searchRange] 로 읽은 값이다
     */
    fun conflicts(
        startAt: Instant,
        confirmedStartAts: Collection<Instant>,
    ): Boolean = confirmedStartAts.any { it == startAt }
}
