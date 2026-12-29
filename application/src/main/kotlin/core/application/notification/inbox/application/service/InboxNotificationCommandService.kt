package core.application.notification.inbox.application.service

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 알림함 기록. 원본 상태 변경과 알림이 함께 커밋되거나 함께 롤백되도록 호출한 쪽의 트랜잭션에만 참여한다.
 * 트랜잭션 없이 부르면 [org.springframework.transaction.IllegalTransactionStateException] 이 난다.
 * 회원 행이 이미 영구 삭제된 수신자는 저장소가 예외 없이 건너뛴다.
 *
 * OS 푸시는 여기서 보내지 않는다. 푸시를 원하는지만 알림과 함께 저장한다.
 */
@Service
class InboxNotificationCommandService(
    private val inboxNotificationPersistencePort: InboxNotificationPersistencePort,
    private val clock: Clock,
) : InboxNotificationCommandUseCase {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun record(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
    ) {
        insert(listOf(recipientId), notification)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun recordAll(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
    ) {
        insert(recipientIds.distinct(), notification)
    }

    private fun insert(
        recipientIds: List<MemberId>,
        notification: InboxNotificationDraft,
    ) {
        if (recipientIds.isEmpty()) return
        require(recipientIds.all { it.value > 0 }) { "recipient id must be positive" }
        inboxNotificationPersistencePort.insertIfAbsent(recipientIds, notification, clock.instant())
    }
}
