package core.application.coffeeChat.home.application.service

import core.domain.coffeeChat.home.service.CoffeeChatHomeCardRule
import core.domain.coffeeChat.request.port.outbound.CoffeeChatMyRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 커피챗 홈의 카드 판정에 쓰는 값을 DB 에서 읽는다. 읽기만 한다.
 *
 * 예정 건수 → 가까운 약속의 신청 ID → 신청 내용 → 상대 표시 정보 → 응답할 신청 → 열어두기 → 미읽음 알림을 차례로 읽는다.
 * 이 조회들이 같은 스냅샷을 보도록 내 커피챗 목록 조회(CoffeeChatMyRequestQueryService)와 같이
 * 읽기 전용 트랜잭션의 격리 수준을 REPEATABLE READ 로 명시한다.
 * 그래야 카드 유형을 정한 건수와 함께 나가는 목록·열어두기 값이 서로 다른 시점의 것이 되지 않는다.
 * 판정 시각은 호출자가 요청마다 한 번 읽어 넘기고, 모든 조회가 그 값을 쓴다.
 *
 * 재사용한 기준
 * - 다가오는 확정 약속: 내 커피챗의 예정 목록과 같은 포트 조회와 같은 경계([CoffeeChatAppointmentPhaseRule])를 쓴다.
 *   그래서 같은 판정 시각이면 [CoffeeChatHomeSnapshot.upcomingAppointmentCount] 는 예정 목록의 totalCount 와 같고,
 *   약속 시작 시각이 된 순간 홈에서도 빠진다. 상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 약속은 남는다.
 * - 응답할 받은 신청: 신청함과 같은 대기 조건(응답 기한이 지나지 않은 대기 신청) 중 지금 회차의 응답자가 나인 것.
 * - 열어두기: 커피챗 설정 조회([CoffeeChatSettingQueryUseCase.isOpen])를 그대로 쓴다. 지금 활성 기수의 설정만 보며,
 *   설정을 저장한 적이 없거나 현재 기수 활동 회원이 아니면 닫힘이다. 활성 기수가 없을 때도 예외 없이 닫힘이다.
 * - 미읽음 알림: 알림함의 미읽음 조회와 같은 포트·보관 기간([InboxNotification.visibleFrom])을 쓴다.
 *   탭(커피챗·모임)을 가리지 않고 하나라도 있으면 true 다(알림함 미읽음 조회의 hasUnread 와 같다).
 *
 * 조회 수는 약속·신청·알림의 양과 무관하다. 다가오는 약속이 없으면 신청 내용·상대·팀 기수 조회는 하지 않는다.
 */
@Component
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class CoffeeChatHomeSnapshotReader(
    private val coffeeChatMyRequestPersistencePort: CoffeeChatMyRequestPersistencePort,
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatSettingQueryUseCase: CoffeeChatSettingQueryUseCase,
    private val inboxNotificationPersistencePort: InboxNotificationPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
) {
    /** [now] 를 판정 시각으로 [memberId] 의 홈 값을 읽는다. */
    fun read(
        memberId: MemberId,
        now: Instant,
    ): CoffeeChatHomeSnapshot {
        val startAfter = CoffeeChatAppointmentPhaseRule.pastUntil(now)
        val upcomingAppointmentCount =
            coffeeChatMyRequestPersistencePort.countUpcomingAppointments(memberId, startAfter)
        val upcomingAppointments =
            if (upcomingAppointmentCount == 0L) {
                emptyList()
            } else {
                load(
                    memberId,
                    coffeeChatMyRequestPersistencePort.findUpcomingAppointments(
                        memberId = memberId,
                        startAfter = startAfter,
                        cursor = null,
                        limit = CoffeeChatHomeCardRule.MAX_UPCOMING_APPOINTMENTS,
                    ),
                )
            }
        return CoffeeChatHomeSnapshot(
            upcomingAppointmentCount = upcomingAppointmentCount,
            upcomingAppointments = upcomingAppointments,
            respondableRequests = coffeeChatMyRequestPersistencePort.findRespondableRequests(memberId, now),
            isOpen = coffeeChatSettingQueryUseCase.isOpen(memberId),
            hasUnreadNotification =
                inboxNotificationPersistencePort
                    .findUnreadAreas(recipientId = memberId, visibleFrom = InboxNotification.visibleFrom(now))
                    .isNotEmpty(),
        )
    }

    /**
     * [keys] 의 신청과 상대 표시 정보를 각각 한 번의 조회로 읽어 [keys] 순서(가까운 순)대로 돌려준다.
     * 내 커피챗 목록과 같이, 읽은 신청이 [viewerId] 의 것인지 한 번 더 확인하고 상대 회원 행이 없는 신청은 없는 것으로 다룬다
     * (회원을 영구 삭제하면 그 회원의 신청이 먼저 지워지므로 실제로는 생기지 않는다).
     * 상대의 팀은 지금 활성 기수의 팀 번호이고, 상대가 그 기수의 활동 회원일 때만 있다.
     * 활성 기수가 없으면 번호가 가장 큰 기수로 읽는다([CohortQueryUseCase.getActiveCohortId]). 이미 확정된 약속의 표시 정보라서다.
     */
    private fun load(
        viewerId: MemberId,
        keys: List<CoffeeChatMyRequestKey>,
    ): List<CoffeeChatHomeSnapshot.Appointment> {
        if (keys.isEmpty()) return emptyList()
        val requests =
            coffeeChatRequestPersistencePort
                .findAllByIds(keys.map { it.id })
                .filter { it.isParty(viewerId) }
                .associateBy { it.requireId() }
        val counterparts =
            coffeeChatMyRequestPersistencePort.findCounterpartsWithTeam(
                memberIds = requests.values.mapTo(linkedSetOf()) { it.counterpartOf(viewerId) },
                cohortId = cohortQueryUseCase.getActiveCohortId(),
            )
        return keys.mapNotNull { key ->
            val request = requests[key.id] ?: return@mapNotNull null
            val counterpart = counterparts[request.counterpartOf(viewerId)] ?: return@mapNotNull null
            CoffeeChatHomeSnapshot.Appointment(request, counterpart)
        }
    }
}
