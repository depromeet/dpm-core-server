package core.persistence.notification.repository

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.dsl.tables.records.InboxNotificationsRecord
import org.jooq.dsl.tables.references.INBOX_NOTIFICATIONS
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * 알림함 영속성. 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 읽고 쓴다.
 */
@Repository
class InboxNotificationRepository(
    private val dsl: DSLContext,
) : InboxNotificationPersistencePort {
    // 수신자 잠금과 INSERT 가 한 트랜잭션에 있어야 회원 영구 삭제와 순서가 정해진다.
    // 서비스를 거치지 않고 이 포트를 직접 불러도 트랜잭션 없이는 실행되지 않게 여기서도 강제한다.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun insertIfAbsent(
        recipientIds: List<MemberId>,
        draft: InboxNotificationDraft,
        createdAt: Instant,
    ) {
        val payload = draft.payload.takeIf { it.isNotEmpty() }?.let(PAYLOAD_MAPPER::writeValueAsString)
        val occurredAt = draft.occurredAt.toUtc()
        val created = createdAt.toUtc()
        // 수신자 순서를 고정해 같은 사건을 동시에 기록하는 트랜잭션끼리 같은 순서로 잠그게 한다.
        val existingRecipientIds = lockExistingRecipients(recipientIds.map { it.value }.distinct().sorted())
        existingRecipientIds.chunked(RECIPIENT_CHUNK_SIZE).forEach { chunk ->
            val insert =
                dsl.insertInto(
                    INBOX_NOTIFICATIONS,
                    INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID,
                    INBOX_NOTIFICATIONS.AREA,
                    INBOX_NOTIFICATIONS.TYPE,
                    INBOX_NOTIFICATIONS.CATEGORY,
                    INBOX_NOTIFICATIONS.TARGET_TYPE,
                    INBOX_NOTIFICATIONS.TARGET_ID,
                    INBOX_NOTIFICATIONS.TITLE,
                    INBOX_NOTIFICATIONS.BODY,
                    INBOX_NOTIFICATIONS.PAYLOAD,
                    INBOX_NOTIFICATIONS.DEDUP_KEY,
                    INBOX_NOTIFICATIONS.PUSH_REQUESTED,
                    INBOX_NOTIFICATIONS.OCCURRED_AT,
                    INBOX_NOTIFICATIONS.CREATED_AT,
                )
            chunk.forEach { recipientId ->
                insert.values(
                    recipientId,
                    draft.area.name,
                    draft.type,
                    draft.category.name,
                    draft.target.type,
                    draft.target.id,
                    draft.title,
                    draft.body,
                    payload,
                    draft.dedupKey,
                    draft.pushRequested,
                    occurredAt,
                    created,
                )
            }
            // (수신자, 영역, 중복 방지 키)가 이미 있으면 아무것도 바꾸지 않는다. 중복 키 오류가 나지 않으므로 호출한 트랜잭션이
            // 롤백 전용으로 바뀌지 않는다. INSERT IGNORE 는 중복 외의 오류까지 삼켜서 쓰지 않는다.
            insert
                .onDuplicateKeyUpdate()
                .set(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID, INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID)
                .execute()
        }
    }

    override fun findPage(
        recipientId: MemberId,
        area: InboxNotificationArea,
        category: InboxNotificationCategory?,
        visibleFrom: Instant,
        cursor: InboxNotificationCursor?,
        limit: Int,
    ): List<InboxNotification> {
        val conditions =
            mutableListOf<Condition>(
                INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.eq(recipientId.value),
                INBOX_NOTIFICATIONS.AREA.eq(area.name),
                INBOX_NOTIFICATIONS.OCCURRED_AT.ge(visibleFrom.toUtc()),
            )
        if (category != null) {
            conditions += INBOX_NOTIFICATIONS.CATEGORY.eq(category.name)
        }
        if (cursor != null) {
            val cursorAt = cursor.occurredAt.toUtc()
            conditions +=
                INBOX_NOTIFICATIONS.OCCURRED_AT.lt(cursorAt).or(
                    INBOX_NOTIFICATIONS.OCCURRED_AT.eq(cursorAt)
                        .and(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.lt(cursor.id.value)),
                )
        }
        return dsl.selectFrom(INBOX_NOTIFICATIONS)
            .where(conditions)
            .orderBy(INBOX_NOTIFICATIONS.OCCURRED_AT.desc(), INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.desc())
            .limit(limit)
            .fetch(::toDomain)
    }

    override fun findUnreadAreas(
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Set<InboxNotificationArea> {
        // 영역마다 EXISTS 로 묻는다. 영역을 동등 조건으로 줘야 (수신자, 영역, 발생 시각) 인덱스에서
        // 보관 기간 안의 행만 범위로 읽고, 읽지 않은 행을 하나 찾으면 바로 멈춘다.
        val areas = InboxNotificationArea.entries
        val from = visibleFrom.toUtc()
        val hasUnread =
            areas.map { area ->
                DSL.field(
                    DSL.exists(
                        dsl.selectOne()
                            .from(INBOX_NOTIFICATIONS)
                            .where(
                                INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.eq(recipientId.value),
                                INBOX_NOTIFICATIONS.AREA.eq(area.name),
                                INBOX_NOTIFICATIONS.OCCURRED_AT.ge(from),
                                INBOX_NOTIFICATIONS.READ_AT.isNull,
                            ),
                    ),
                ).`as`(area.name)
            }
        val row = requireNotNull(dsl.select(hasUnread).fetchOne())
        return areas.filterIndexedTo(mutableSetOf()) { index, _ -> row.get(index, Boolean::class.java) == true }
    }

    override fun markAsRead(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
        readAt: Instant,
    ): Boolean =
        dsl.update(INBOX_NOTIFICATIONS)
            .set(INBOX_NOTIFICATIONS.READ_AT, readAt.toUtc())
            .where(
                INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.eq(id.value),
                INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.eq(recipientId.value),
                INBOX_NOTIFICATIONS.READ_AT.isNull,
                INBOX_NOTIFICATIONS.OCCURRED_AT.ge(visibleFrom.toUtc()),
            )
            .execute() == 1

    override fun existsVisible(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Boolean =
        dsl.fetchExists(
            dsl.selectOne()
                .from(INBOX_NOTIFICATIONS)
                .where(
                    INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.eq(id.value),
                    INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.eq(recipientId.value),
                    INBOX_NOTIFICATIONS.OCCURRED_AT.ge(visibleFrom.toUtc()),
                ),
        )

    /**
     * 수신자 회원 행을 회원 ID 오름차순으로 공유 잠금하고 남아 있는 회원만 돌려준다.
     *
     * 회원 영구 삭제는 회원 행을 먼저 배타 잠금한 뒤 알림함을 지운다. 그래서 공유 잠금만으로 삭제와 순서가 정해진다.
     * 삭제가 먼저면 여기서 회원 행이 보이지 않아 건너뛰고, 기록이 먼저면 삭제가 이 트랜잭션이 끝나길 기다렸다가
     * 방금 넣은 알림까지 지운다. 어느 쪽이든 삭제된 회원의 알림이 남지 않는다.
     * 잠금 읽기라서 격리 수준과 관계없이 커밋된 최신 상태를 본다.
     */
    private fun lockExistingRecipients(sortedRecipientIds: List<Long>): List<Long> =
        sortedRecipientIds.chunked(RECIPIENT_CHUNK_SIZE).flatMap { chunk ->
            dsl.select(MEMBERS.MEMBER_ID)
                .from(MEMBERS)
                .where(MEMBERS.MEMBER_ID.`in`(chunk))
                .orderBy(MEMBERS.MEMBER_ID.asc())
                .forShare()
                .fetch(MEMBERS.MEMBER_ID)
                .filterNotNull()
        }

    private fun toDomain(record: InboxNotificationsRecord): InboxNotification =
        InboxNotification(
            id = InboxNotificationId(requireNotNull(record.inboxNotificationId)),
            recipientId = MemberId(requireNotNull(record.recipientMemberId)),
            area = InboxNotificationArea.valueOf(requireNotNull(record.area)),
            type = requireNotNull(record.type),
            category = InboxNotificationCategory.valueOf(requireNotNull(record.category)),
            target =
                InboxNotificationTarget(
                    type = requireNotNull(record.targetType),
                    id = requireNotNull(record.targetId),
                ),
            title = requireNotNull(record.title),
            body = requireNotNull(record.body),
            payload = record.payload?.let { PAYLOAD_MAPPER.readValue<Map<String, String>>(it) }.orEmpty(),
            occurredAt = requireNotNull(record.occurredAt).toInstant(ZoneOffset.UTC),
            readAt = record.readAt?.toInstant(ZoneOffset.UTC),
            pushRequested = requireNotNull(record.pushRequested),
        )

    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(this, ZoneOffset.UTC)

    companion object {
        private const val RECIPIENT_CHUNK_SIZE = 500
        private val PAYLOAD_MAPPER = jacksonObjectMapper()
    }
}
