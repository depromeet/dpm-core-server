package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 알림함의 커피챗 알림이 가리키는 신청의 지금 상태와, 알림함 주인이 지금 할 수 있는 행동을 알려 준다.
 *
 * - 한 페이지에 나온 신청을 한 번의 조회로 읽는다. 콕 찌르기 가능 여부를 정하는 찌른 기록도 한 번에 읽는다.
 * - 상태와 행동은 신청 상세와 같은 판정이다. 응답 기한이 지난 대기 신청은 EXPIRED 이고 행동이 없다.
 *   행동 이름은 ACCEPT, REJECT, WITHDRAW, NUDGE 다.
 * - 행동은 신청의 상태·회차·후보 일시만으로 정한다. 두 사람의 활동 자격과 확정 일정 충돌은 목록을 만들 때 보지 않고
 *   수락 요청에서만 다시 검사하므로, ACCEPT 가 있어도 수락이 409-11·409-12 로 거절될 수 있다.
 * - 삭제된 신청(회원 영구 삭제로 함께 지워진 신청)은 결과에서 뺀다. 알림함은 그런 알림을 행동 없이 내려준다.
 * - 알림함 주인이 당사자가 아닌 신청과, 신청이 아닌 종류의 원본도 결과에서 뺀다.
 *
 * 버튼은 화면 표시용이다. 수락·거절·철회·콕 찌르기 요청에서 당사자 여부와 상태를 다시 판정한다.
 */
@Component
class CoffeeChatRequestInboxActionResolver(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatRequestActionResolver: CoffeeChatRequestActionResolver,
    private val clock: Clock,
) : InboxNotificationActionResolver {
    override val area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT

    override fun resolve(
        recipientId: MemberId,
        targets: Set<InboxNotificationTarget>,
    ): Map<InboxNotificationTarget, InboxNotificationTargetState> {
        val requestIds =
            targets
                .filter { it.type == CoffeeChatNotificationType.REQUEST_TARGET_TYPE }
                .map { CoffeeChatRequestId(it.id) }
        if (requestIds.isEmpty()) return emptyMap()
        val now = clock.instant()
        val requests = coffeeChatRequestPersistencePort.findAllByIds(requestIds).filter { it.isParty(recipientId) }
        val actions = coffeeChatRequestActionResolver.resolveAll(requests, recipientId, now)
        return requests
            .associate { request ->
                InboxNotificationTarget(
                    type = CoffeeChatNotificationType.REQUEST_TARGET_TYPE,
                    id = request.requireId().value,
                ) to
                    InboxNotificationTargetState(
                        availableActions = actions.getValue(request.requireId()).map { it.name },
                        status = request.statusAt(now).name,
                    )
            }
    }
}
