package core.domain.notification.push.port.inbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.push.vo.InboxPushOptions

/**
 * 알림함에 알림을 기록하면서 OS 푸시 발송도 함께 요청하는 창구.
 * 어떤 알림에 푸시를 보낼지는 호출하는 도메인이 정한다. 여기서는 유형으로 가리지 않는다.
 *
 * 알림 기록 규칙은 [core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase] 와 같다.
 * 반드시 원본 상태를 바꾸는 트랜잭션 안에서 호출하며, 알림과 발송 작업이 그 트랜잭션과 함께 커밋되거나 롤백된다.
 * 발송 작업은 알림 행 한 건에 하나만 만든다. 같은 사건을 다시 기록해도 작업이 늘지 않고 푸시도 다시 나가지 않는다.
 * 실제 전송은 커밋된 뒤에 시작하고, 그때 전송하지 못한 작업은 복구 주기가 이어서 처리한다.
 *
 * [notification] 은 pushRequested 가 true 여야 한다. 푸시가 필요 없는 알림은 기존 창구로 기록한다.
 *
 * 최초 기록 우선: 발송 작업은 알림 행에 저장된 푸시 요청 여부를 따른다. 같은 중복 방지 키로 먼저 푸시 없이 기록된 알림에는
 * 나중에 이 창구로 다시 요청해도 알림 행이 바뀌지 않으므로 발송 작업이 생기지 않고 푸시도 나가지 않는다.
 * 한 사건을 푸시와 함께 알리려면 그 사건의 첫 기록을 이 창구로 해야 한다.
 */
interface InboxNotificationPushCommandUseCase {
    fun recordWithPush(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    )

    /** 수신자마다 알림 한 건과 발송 작업 하나를 만든다. 같은 회원이 여러 번 들어 있어도 한 건만 만든다. */
    fun recordAllWithPush(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    )
}
