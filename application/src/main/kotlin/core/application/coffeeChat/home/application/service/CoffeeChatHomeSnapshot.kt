package core.application.coffeeChat.home.application.service

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatRespondableRequests
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatTeamCounterpart

/**
 * 커피챗 홈이 한 스냅샷에서 읽은 값. [CoffeeChatHomeSnapshotReader] 가 만든다.
 *
 * @property upcomingAppointmentCount 다가오는 확정 약속의 전체 건수. [upcomingAppointments] 의 크기와 다를 수 있다
 * @property upcomingAppointments 다가오는 확정 약속 중 가까운 순으로 홈에 싣는 것
 * @property respondableRequests 지금 내가 응답할 받은 신청
 * @property isOpen 현재 기수에서 커피챗을 열어 두었는지
 * @property hasUnreadNotification 알림함에 읽지 않은 알림이 있는지
 */
data class CoffeeChatHomeSnapshot(
    val upcomingAppointmentCount: Long,
    val upcomingAppointments: List<Appointment>,
    val respondableRequests: CoffeeChatRespondableRequests,
    val isOpen: Boolean,
    val hasUnreadNotification: Boolean,
) {
    /** 확정된 약속 한 건과 상대의 표시 정보. */
    data class Appointment(
        val request: CoffeeChatRequest,
        val counterpart: CoffeeChatTeamCounterpart,
    )
}
