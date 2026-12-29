package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.notification.CoffeeChatPushPolicy
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.port.outbound.InboxPushSendGuard
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 커피챗 알림의 OS 푸시를 보내기 직전에, 신청이 아직 그 알림을 보낼 상태인지 다시 확인한다.
 *
 * 알림을 기록한 뒤 발송까지 시간이 벌어질 수 있다(재시도, 서버 중단 뒤 복구). 그 사이 신청이 응답·철회·만료됐으면
 * 신청 도착과 응답 리마인드를, 확정 상태가 아니게 됐으면 확정·만남 리마인드를 보내지 않는다.
 * 판정 기준은 [CoffeeChatPushPolicy.canSend] 한 곳에 있다. 알림함에 남은 알림은 그대로 둔다.
 *
 * - 신청이 지워졌으면(회원 영구 삭제) 보내지 않는다.
 * - 신청이 아닌 종류의 원본은 여기서 막지 않는다.
 * - 발송 작업을 선점한 READ_COMMITTED 트랜잭션 안에서 불리므로 신청을 한 번 읽기만 한다.
 */
@Component
class CoffeeChatRequestPushSendGuard(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val clock: Clock,
) : InboxPushSendGuard {
    override val area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT

    override fun canSend(
        recipientId: MemberId,
        type: String,
        target: InboxNotificationTarget,
    ): Boolean {
        if (target.type != CoffeeChatNotificationType.REQUEST_TARGET_TYPE) return true
        val request = coffeeChatRequestPersistencePort.findById(CoffeeChatRequestId(target.id)) ?: return false
        return CoffeeChatPushPolicy.canSend(type, request, recipientId, clock.instant())
    }
}
