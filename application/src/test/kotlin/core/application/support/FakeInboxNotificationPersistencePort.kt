package core.application.support

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import core.domain.notification.inbox.vo.InboxNotificationType
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * 알림함 인메모리 포트. 중복 키 무시·정렬·커서·보관 기준을 운영 쿼리와 같은 규칙으로 흉내 낸다.
 * 실제 MySQL 의 중복 무시, 동시 기록, 회원 행 잠금, 트랜잭션 참여는 통합 테스트에서 검증한다.
 */
class FakeInboxNotificationPersistencePort : InboxNotificationPersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, Row>()

    /** 회원 행이 없는(영구 삭제된) 수신자. 기록할 때 예외 없이 건너뛴다. */
    val purgedMemberIds = mutableSetOf<MemberId>()

    @Synchronized
    override fun insertIfAbsent(
        recipientIds: List<MemberId>,
        draft: InboxNotificationDraft,
        createdAt: Instant,
    ) {
        recipientIds.filterNot { it in purgedMemberIds }.forEach { recipientId ->
            val exists =
                rows.values.any {
                    it.notification.recipientId == recipientId &&
                        it.notification.area == draft.area &&
                        it.dedupKey == draft.dedupKey
                }
            if (exists) return@forEach
            val id = sequence.incrementAndGet()
            rows[id] =
                Row(
                    dedupKey = draft.dedupKey,
                    notification =
                        InboxNotification(
                            id = InboxNotificationId(id),
                            recipientId = recipientId,
                            area = draft.area,
                            type = draft.type,
                            category = draft.category,
                            target = draft.target,
                            title = draft.title,
                            body = draft.body,
                            payload = draft.payload,
                            occurredAt = draft.occurredAt,
                            readAt = null,
                            pushRequested = draft.pushRequested,
                        ),
                )
        }
    }

    @Synchronized
    override fun findPage(
        recipientId: MemberId,
        area: InboxNotificationArea,
        category: InboxNotificationCategory?,
        visibleFrom: Instant,
        cursor: InboxNotificationCursor?,
        limit: Int,
    ): List<InboxNotification> =
        rows.values.map { it.notification }
            .filter { it.recipientId == recipientId && it.area == area && !it.occurredAt.isBefore(visibleFrom) }
            .filter { category == null || it.category == category }
            .filter {
                cursor == null ||
                    it.occurredAt.isBefore(cursor.occurredAt) ||
                    (it.occurredAt == cursor.occurredAt && it.id.value < cursor.id.value)
            }
            .sortedWith(compareByDescending<InboxNotification> { it.occurredAt }.thenByDescending { it.id.value })
            .take(limit)

    @Synchronized
    override fun findUnreadAreas(
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Set<InboxNotificationArea> =
        rows.values.map { it.notification }
            .filter { it.recipientId == recipientId && it.readAt == null && !it.occurredAt.isBefore(visibleFrom) }
            .mapTo(mutableSetOf()) { it.area }

    @Synchronized
    override fun markAsRead(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
        readAt: Instant,
    ): Boolean {
        val row = rows[id.value] ?: return false
        val current = row.notification
        if (current.recipientId != recipientId || current.readAt != null || current.occurredAt.isBefore(visibleFrom)) {
            return false
        }
        rows[id.value] = row.copy(notification = current.copy(readAt = readAt))
        return true
    }

    @Synchronized
    override fun existsVisible(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Boolean {
        val notification = rows[id.value]?.notification ?: return false
        return notification.recipientId == recipientId && !notification.occurredAt.isBefore(visibleFrom)
    }

    @Synchronized
    fun all(): List<InboxNotification> = rows.values.map { it.notification }

    @Synchronized
    fun clear() {
        rows.clear()
        purgedMemberIds.clear()
        sequence.set(0)
    }

    private data class Row(
        val dedupKey: String,
        val notification: InboxNotification,
    )

    private fun InboxNotification.copy(readAt: Instant?): InboxNotification =
        InboxNotification(
            id = id,
            recipientId = recipientId,
            area = area,
            type = type,
            category = category,
            target = target,
            title = title,
            body = body,
            payload = payload,
            occurredAt = occurredAt,
            readAt = readAt,
            pushRequested = pushRequested,
        )
}

/** 테스트용 알림 유형. 실제 유형은 각 도메인이 자기 패키지에 선언한다. */
enum class TestInboxNotificationType(
    override val area: InboxNotificationArea,
) : InboxNotificationType {
    COFFEE_CHAT_REQUEST_RECEIVED(InboxNotificationArea.COFFEE_CHAT),
    COFFEE_CHAT_REQUEST_SENT(InboxNotificationArea.COFFEE_CHAT),
    COFFEE_CHAT_REMINDER(InboxNotificationArea.COFFEE_CHAT),
    GATHERING_INVITED(InboxNotificationArea.GATHERING),
    ;

    override val code: String get() = name
}

object InboxNotificationFixtures {
    fun draft(
        type: InboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
        category: InboxNotificationCategory = InboxNotificationCategory.RECEIVED,
        targetId: Long = 1L,
        targetType: String = "COFFEE_CHAT_REQUEST",
        occurredAt: Instant,
        dedupKey: String,
        title: String = "커피챗 신청이 도착했어요",
        body: String = "신청 내용을 확인해 주세요",
        pushRequested: Boolean = false,
        payload: Map<String, String> = emptyMap(),
    ): InboxNotificationDraft =
        InboxNotificationDraft.of(
            type = type,
            category = category,
            target = InboxNotificationTarget(type = targetType, id = targetId),
            title = title,
            body = body,
            occurredAt = occurredAt,
            dedupKey = dedupKey,
            pushRequested = pushRequested,
            payload = payload,
        )
}

/** 호출 횟수와 넘겨받은 원본을 기록하는 가짜 행동 조회 포트. */
class FakeInboxNotificationActionResolver(
    override val area: InboxNotificationArea,
    private val states: Map<InboxNotificationTarget, InboxNotificationTargetState> = emptyMap(),
) : InboxNotificationActionResolver {
    val calls = mutableListOf<Pair<MemberId, Set<InboxNotificationTarget>>>()

    @Synchronized
    override fun resolve(
        recipientId: MemberId,
        targets: Set<InboxNotificationTarget>,
    ): Map<InboxNotificationTarget, InboxNotificationTargetState> {
        calls += recipientId to targets
        return states.filterKeys { it in targets }
    }
}
