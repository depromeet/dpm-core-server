package core.application.notification.push.application.service

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.vo.InboxPushOptions
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 알림 기록과 푸시 발송 작업 생성을 호출한 쪽의 트랜잭션 하나에 묶는다.
 *
 * 알림 기록은 신규인지 중복인지 알려주지 않으므로, 기록한 뒤 (수신자, 영역, 중복 방지 키)로 알림 행을 다시 찾아
 * 작업을 만든다. 작업은 알림 행마다 하나만 만들어지므로 같은 사건을 다시 기록해도 늘지 않는다.
 * 전송은 여기서 하지 않는다. 커밋된 뒤에 한 번 시도하도록 예약만 하고, 그 시도가 실행되지 못해도
 * 작업이 DB 에 남아 있어 복구 주기가 이어서 처리한다.
 */
@Service
class InboxNotificationPushCommandService(
    private val inboxNotificationCommandUseCase: InboxNotificationCommandUseCase,
    private val inboxPushDeliveryPersistencePort: InboxPushDeliveryPersistencePort,
    private val immediateDispatch: InboxPushImmediateDispatch,
    private val clock: Clock,
) : InboxNotificationPushCommandUseCase {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordWithPush(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        record(listOf(recipientId), notification, push)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordAllWithPush(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        record(recipientIds.distinct(), notification, push)
    }

    private fun record(
        recipientIds: List<MemberId>,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        require(notification.pushRequested) { "push delivery requires a notification with pushRequested = true" }
        if (recipientIds.isEmpty()) return
        inboxNotificationCommandUseCase.recordAll(recipientIds, notification)

        val now = clock.instant()
        inboxPushDeliveryPersistencePort.createIfAbsent(
            recipientIds = recipientIds,
            area = notification.area,
            dedupKey = notification.dedupKey,
            validUntil = push.validUntil,
            firstAttemptAt = push.sendAt ?: now,
            createdAt = now,
        )
        // 예약 발송은 시각이 될 때까지 복구 주기에 맡긴다. 지금 보낼 수 있는 작업만 커밋 후 바로 시도한다.
        val dueIds =
            inboxPushDeliveryPersistencePort.findDueIds(
                recipientIds = recipientIds,
                area = notification.area,
                dedupKey = notification.dedupKey,
                now = now,
            )
        if (dueIds.isNotEmpty()) {
            immediateDispatch.afterCommit(dueIds)
        }
    }
}
