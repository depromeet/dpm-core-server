package core.domain.coffeeChat.request.service

import java.time.Instant

/**
 * 확정된 약속이 "예정된 약속"인지 "지난 약속"인지 가르는 규칙. 내 커피챗의 예정 목록과 히스토리의 만남 기록이 이 한 곳을 쓴다.
 *
 * 지금 규칙: **약속 시작 시각이 지났는지**만 본다. 시작 시각이 현재보다 뒤면 예정이고, 현재와 같거나 앞서면 지난 약속이다.
 * 약속 한 건이 차지하는 시간(소요 시간)과 "만남 완료" 상태 전환이 아직 정해지지 않았기 때문이다.
 * 그래서 19:00 약속은 19:00 이 된 순간 예정 목록에서 빠지고 만남 기록(만난 횟수)에 들어간다.
 * 실제로 만났는지(노쇼)와 확정된 약속의 취소도 아직 구분하지 않는다.
 *
 * 소요 시간이 정해지면 바꿀 곳은 이 객체뿐이다.
 * - [pastUntil] 을 `now - 소요 시간` 으로 바꾸면 약속이 끝난 뒤에야 지난 약속으로 넘어간다.
 * - 만남 완료를 따로 저장하는 상태가 생기면 이 규칙 대신 그 상태로 가르도록 조회 조건을 함께 바꾼다.
 * 저장소는 [pastUntil] 이 준 시각으로만 거르고 예정·지남을 스스로 판단하지 않는다.
 */
object CoffeeChatAppointmentPhaseRule {
    /**
     * [now] 에 지난 약속으로 보는 시작 시각의 마지막 값(이 시각 포함).
     * 시작 시각이 이 값보다 뒤인 확정 약속이 예정된 약속이다.
     */
    fun pastUntil(now: Instant): Instant = now

    /** [startAt] 에 시작하는 확정 약속이 [now] 에 아직 예정된 약속인지. */
    fun isUpcoming(
        startAt: Instant,
        now: Instant,
    ): Boolean = startAt.isAfter(pastUntil(now))
}
