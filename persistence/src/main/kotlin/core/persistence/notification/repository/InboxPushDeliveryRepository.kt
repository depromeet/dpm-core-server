package core.persistence.notification.repository

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.aggregate.InboxPushDelivery
import core.domain.notification.push.aggregate.InboxPushDevice
import core.domain.notification.push.aggregate.InboxPushReceiptCheck
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.vo.InboxPushDeliveryId
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.INBOX_NOTIFICATIONS
import org.jooq.dsl.tables.references.INBOX_PUSH_DELIVERIES
import org.jooq.dsl.tables.references.INBOX_PUSH_DELIVERY_DEVICES
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 알림함 푸시 발송 작업과 기기별 발송 영속성. 시각은 알림함과 같이 UTC 기준 DATETIME(6) 으로 읽고 쓴다.
 *
 * 토큰 원문은 이 저장소가 다루지 않는다. 기기는 토큰 해시로만 구분한다.
 */
@Repository
class InboxPushDeliveryRepository(
    private val dsl: DSLContext,
) : InboxPushDeliveryPersistencePort {
    override fun createIfAbsent(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        validUntil: Instant,
        firstAttemptAt: Instant,
        createdAt: Instant,
    ) {
        val created = createdAt.toUtc()
        recipientIds.map { it.value }.distinct().sorted().chunked(RECIPIENT_CHUNK_SIZE).forEach { chunk ->
            // 알림 기록은 신규인지 중복인지 알려주지 않는다. 같은 트랜잭션에서 알림 행을 유일 인덱스로 다시 찾아 작업을 만들고,
            // 이미 작업이 있는 알림은 아무것도 바꾸지 않는다. 그래서 같은 사건을 다시 기록해도 작업이 늘지 않는다.
            dsl.insertInto(INBOX_PUSH_DELIVERIES)
                .columns(
                    listOf(
                        INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID,
                        INBOX_PUSH_DELIVERIES.STATUS,
                        INBOX_PUSH_DELIVERIES.VALID_UNTIL,
                        INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT,
                        INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT,
                        INBOX_PUSH_DELIVERIES.CREATED_AT,
                        INBOX_PUSH_DELIVERIES.UPDATED_AT,
                    ),
                ).select(
                    dsl.select(
                        INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID,
                        DSL.value(InboxPushDeliveryStatus.PENDING.name),
                        DSL.value(validUntil.toUtc()),
                        DSL.value(firstAttemptAt.toUtc()),
                        DSL.value(0),
                        DSL.value(created),
                        DSL.value(created),
                    ).from(INBOX_NOTIFICATIONS)
                        .where(
                            INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.`in`(chunk),
                            INBOX_NOTIFICATIONS.AREA.eq(area.name),
                            INBOX_NOTIFICATIONS.DEDUP_KEY.eq(dedupKey),
                            INBOX_NOTIFICATIONS.PUSH_REQUESTED.isTrue,
                        ).orderBy(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.asc()),
                ).onDuplicateKeyUpdate()
                .set(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID, INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
                .execute()
        }
    }

    override fun findDueIds(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        now: Instant,
    ): List<InboxPushDeliveryId> =
        recipientIds.map { it.value }.distinct().sorted().chunked(RECIPIENT_CHUNK_SIZE).flatMap { chunk ->
            dsl.select(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
                .from(INBOX_PUSH_DELIVERIES)
                .join(INBOX_NOTIFICATIONS)
                .on(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.eq(INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID))
                .where(
                    INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID.`in`(chunk),
                    INBOX_NOTIFICATIONS.AREA.eq(area.name),
                    INBOX_NOTIFICATIONS.DEDUP_KEY.eq(dedupKey),
                    INBOX_PUSH_DELIVERIES.STATUS.eq(InboxPushDeliveryStatus.PENDING.name),
                    INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT.le(now.toUtc()),
                ).orderBy(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.asc())
                .fetch(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
                .filterNotNull()
                .map(::InboxPushDeliveryId)
        }

    override fun findDueIds(
        now: Instant,
        limit: Int,
    ): List<InboxPushDeliveryId> =
        dsl.select(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
            .from(INBOX_PUSH_DELIVERIES)
            .where(
                INBOX_PUSH_DELIVERIES.STATUS.`in`(CLAIMABLE_STATUSES),
                INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT.le(now.toUtc()),
            ).orderBy(INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT.asc(), INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.asc())
            .limit(limit)
            .fetch(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
            .filterNotNull()
            .map(::InboxPushDeliveryId)

    override fun claim(
        id: InboxPushDeliveryId,
        claimToken: String,
        now: Instant,
        claimedUntil: Instant,
    ): InboxPushDelivery? {
        // 조건 확인과 선점을 한 문장으로 한다. 동시에 들어온 실행자는 행 잠금에서 기다렸다가 바뀐 행을 다시 평가하므로
        // 하나만 1행을 갱신한다. PROCESSING 의 next_attempt_at 은 선점 만료 시각이라 같은 조건으로 만료된 선점도 이어받는다.
        val claimed =
            dsl.update(INBOX_PUSH_DELIVERIES)
                .set(INBOX_PUSH_DELIVERIES.STATUS, InboxPushDeliveryStatus.PROCESSING.name)
                .set(INBOX_PUSH_DELIVERIES.CLAIM_TOKEN, claimToken)
                .set(INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT, claimedUntil.toUtc())
                .set(INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT, INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT.plus(1))
                .set(INBOX_PUSH_DELIVERIES.UPDATED_AT, now.toUtc())
                .where(
                    INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(id.value),
                    INBOX_PUSH_DELIVERIES.STATUS.`in`(CLAIMABLE_STATUSES),
                    INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT.le(now.toUtc()),
                ).execute()
        if (claimed != 1) return null

        val row =
            dsl.select(
                INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID,
                INBOX_PUSH_DELIVERIES.VALID_UNTIL,
                INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT,
                INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID,
                INBOX_NOTIFICATIONS.AREA,
                INBOX_NOTIFICATIONS.TYPE,
                INBOX_NOTIFICATIONS.TARGET_TYPE,
                INBOX_NOTIFICATIONS.TARGET_ID,
                INBOX_NOTIFICATIONS.TITLE,
                INBOX_NOTIFICATIONS.BODY,
            ).from(INBOX_PUSH_DELIVERIES)
                .join(INBOX_NOTIFICATIONS)
                .on(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.eq(INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID))
                .where(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(id.value))
                .fetchOne() ?: return null
        return InboxPushDelivery(
            id = id,
            inboxNotificationId = InboxNotificationId(requireNotNull(row[INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID])),
            recipientId = MemberId(requireNotNull(row[INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID])),
            area = InboxNotificationArea.valueOf(requireNotNull(row[INBOX_NOTIFICATIONS.AREA])),
            type = requireNotNull(row[INBOX_NOTIFICATIONS.TYPE]),
            target =
                InboxNotificationTarget(
                    type = requireNotNull(row[INBOX_NOTIFICATIONS.TARGET_TYPE]),
                    id = requireNotNull(row[INBOX_NOTIFICATIONS.TARGET_ID]),
                ),
            title = requireNotNull(row[INBOX_NOTIFICATIONS.TITLE]),
            body = requireNotNull(row[INBOX_NOTIFICATIONS.BODY]),
            validUntil = requireNotNull(row[INBOX_PUSH_DELIVERIES.VALID_UNTIL]).toInstant(ZoneOffset.UTC),
            attemptCount = requireNotNull(row[INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT]),
            claimToken = claimToken,
        )
    }

    override fun holdsClaim(
        id: InboxPushDeliveryId,
        claimToken: String,
    ): Boolean =
        dsl.select(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID)
            .from(INBOX_PUSH_DELIVERIES)
            .where(claimedBy(id, claimToken))
            .forUpdate()
            .fetchOne() != null

    override fun renewClaim(
        id: InboxPushDeliveryId,
        claimToken: String,
        now: Instant,
        claimedUntil: Instant,
    ): Boolean =
        // 이어받은 실행자가 있으면 claim_token 이 바뀌어 0행이 된다. 조건에 맞으면 값이 같아도 1행으로 센다
        // (드라이버가 바뀐 행이 아니라 조건에 맞은 행 수를 돌려준다).
        dsl.update(INBOX_PUSH_DELIVERIES)
            .set(INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT, claimedUntil.toUtc())
            .set(INBOX_PUSH_DELIVERIES.UPDATED_AT, now.toUtc())
            .where(claimedBy(id, claimToken))
            .execute() == 1

    override fun finish(
        id: InboxPushDeliveryId,
        claimToken: String,
        status: InboxPushDeliveryStatus,
        now: Instant,
    ): Boolean {
        require(status !in OPEN_STATUSES) { "finish requires a closed status" }
        return dsl.update(INBOX_PUSH_DELIVERIES)
            .set(INBOX_PUSH_DELIVERIES.STATUS, status.name)
            .setNull(INBOX_PUSH_DELIVERIES.CLAIM_TOKEN)
            .set(INBOX_PUSH_DELIVERIES.UPDATED_AT, now.toUtc())
            .where(claimedBy(id, claimToken))
            .execute() == 1
    }

    override fun reschedule(
        id: InboxPushDeliveryId,
        claimToken: String,
        nextAttemptAt: Instant,
        now: Instant,
    ): Boolean =
        dsl.update(INBOX_PUSH_DELIVERIES)
            .set(INBOX_PUSH_DELIVERIES.STATUS, InboxPushDeliveryStatus.PENDING.name)
            .setNull(INBOX_PUSH_DELIVERIES.CLAIM_TOKEN)
            .set(INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT, nextAttemptAt.toUtc())
            .set(INBOX_PUSH_DELIVERIES.UPDATED_AT, now.toUtc())
            .where(claimedBy(id, claimToken))
            .execute() == 1

    override fun postpone(
        id: InboxPushDeliveryId,
        now: Instant,
        delayAfter: (attemptCount: Int) -> Duration,
    ): Boolean {
        // 선점 조건과 같은 조건으로 행을 잠그고 읽는다. 그사이 다른 실행자가 선점했거나 끝낸 작업은 여기서 걸러진다.
        val attemptCount =
            dsl.select(INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT)
                .from(INBOX_PUSH_DELIVERIES)
                .where(
                    INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(id.value),
                    INBOX_PUSH_DELIVERIES.STATUS.`in`(CLAIMABLE_STATUSES),
                    INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT.le(now.toUtc()),
                ).forUpdate()
                .fetchOne(INBOX_PUSH_DELIVERIES.ATTEMPT_COUNT) ?: return false
        return dsl.update(INBOX_PUSH_DELIVERIES)
            .set(INBOX_PUSH_DELIVERIES.NEXT_ATTEMPT_AT, now.plus(delayAfter(attemptCount)).toUtc())
            .set(INBOX_PUSH_DELIVERIES.UPDATED_AT, now.toUtc())
            .where(INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(id.value))
            .execute() == 1
    }

    override fun findDevices(id: InboxPushDeliveryId): List<InboxPushDevice> =
        dsl.select(
            INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH,
            INBOX_PUSH_DELIVERY_DEVICES.STATUS,
            INBOX_PUSH_DELIVERY_DEVICES.ATTEMPT_COUNT,
            INBOX_PUSH_DELIVERY_DEVICES.TICKET_ID,
            INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE,
        ).from(INBOX_PUSH_DELIVERY_DEVICES)
            .where(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_ID.eq(id.value))
            .orderBy(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.asc())
            .fetch { row ->
                InboxPushDevice(
                    tokenHash = requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH]),
                    status = InboxPushDeviceStatus.valueOf(requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.STATUS])),
                    attemptCount = requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.ATTEMPT_COUNT]),
                    ticketId = row[INBOX_PUSH_DELIVERY_DEVICES.TICKET_ID],
                    errorCode = row[INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE],
                )
            }

    override fun markSending(
        id: InboxPushDeliveryId,
        tokenRegistrations: Map<String, Long>,
        now: Instant,
    ) {
        if (tokenRegistrations.isEmpty()) return
        val at = now.toUtc()
        val insert =
            dsl.insertInto(
                INBOX_PUSH_DELIVERY_DEVICES,
                INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_ID,
                INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH,
                INBOX_PUSH_DELIVERY_DEVICES.NOTIFICATION_TOKEN_ID,
                INBOX_PUSH_DELIVERY_DEVICES.STATUS,
                INBOX_PUSH_DELIVERY_DEVICES.ATTEMPT_COUNT,
                INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_ATTEMPT_COUNT,
                INBOX_PUSH_DELIVERY_DEVICES.CREATED_AT,
                INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT,
            )
        // 같은 순서로 잠그도록 해시 순서를 고정한다.
        val registrations = tokenRegistrations.toSortedMap()
        registrations.forEach { (hash, registrationId) ->
            insert.values(id.value, hash, registrationId, InboxPushDeviceStatus.SENDING.name, 1, 0, at, at)
        }
        // (작업, 토큰)당 한 행이다. 이미 행이 있는 기기(재시도 대기)는 상태를 바꾸고 시도 횟수를 올린다.
        // 토큰 등록 행도 이번 요청에 쓰는 것으로 바꾼다. 행마다 값이 달라 기존 행의 해시로 골라 넣는다.
        insert
            .onDuplicateKeyUpdate()
            .set(
                INBOX_PUSH_DELIVERY_DEVICES.NOTIFICATION_TOKEN_ID,
                DSL.case_(INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH)
                    .mapValues(registrations)
                    .otherwise(INBOX_PUSH_DELIVERY_DEVICES.NOTIFICATION_TOKEN_ID),
            ).set(INBOX_PUSH_DELIVERY_DEVICES.STATUS, InboxPushDeviceStatus.SENDING.name)
            .set(INBOX_PUSH_DELIVERY_DEVICES.ATTEMPT_COUNT, INBOX_PUSH_DELIVERY_DEVICES.ATTEMPT_COUNT.plus(1))
            .setNull(INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE)
            .set(INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT, at)
            .execute()
    }

    override fun transitionDevices(
        id: InboxPushDeliveryId,
        from: InboxPushDeviceStatus,
        to: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
        tokenHashes: Collection<String>?,
    ): Int {
        if (tokenHashes != null && tokenHashes.isEmpty()) return 0
        val conditions =
            mutableListOf(
                INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_ID.eq(id.value),
                INBOX_PUSH_DELIVERY_DEVICES.STATUS.eq(from.name),
            )
        if (tokenHashes != null) {
            conditions += INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH.`in`(tokenHashes)
        }
        // 대상 행을 잠금 없이 먼저 찾고 기본키로만 갱신한다. (작업, 상태) 조건으로 바로 UPDATE 하면 해당 행이 없을 때
        // 인덱스 갭 잠금이 남고, 같은 트랜잭션의 기기 행 INSERT 가 다른 작업의 갭 잠금과 서로 기다려 교착이 난다.
        // 이 작업의 SENDING·RETRY_WAITING 행은 작업을 선점한(작업 행을 잠근) 트랜잭션만 바꾸므로 읽은 뒤 바뀌지 않는다.
        val deviceIds =
            dsl.select(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID)
                .from(INBOX_PUSH_DELIVERY_DEVICES)
                .where(conditions)
                .orderBy(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.asc())
                .fetch(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID)
                .filterNotNull()
        if (deviceIds.isEmpty()) return 0
        return dsl.update(INBOX_PUSH_DELIVERY_DEVICES)
            .set(INBOX_PUSH_DELIVERY_DEVICES.STATUS, to.name)
            .set(INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE, errorCode?.take(MAX_ERROR_CODE_LENGTH))
            .set(INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT, now.toUtc())
            .where(
                INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.`in`(deviceIds),
                INBOX_PUSH_DELIVERY_DEVICES.STATUS.eq(from.name),
            ).execute()
    }

    override fun markTicketed(
        id: InboxPushDeliveryId,
        tokenHash: String,
        ticketId: String,
        ticketedAt: Instant,
        receiptCheckAfter: Instant,
    ): Boolean =
        dsl.update(INBOX_PUSH_DELIVERY_DEVICES)
            .set(INBOX_PUSH_DELIVERY_DEVICES.STATUS, InboxPushDeviceStatus.TICKETED.name)
            .set(INBOX_PUSH_DELIVERY_DEVICES.TICKET_ID, ticketId)
            .setNull(INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE)
            .set(INBOX_PUSH_DELIVERY_DEVICES.TICKETED_AT, ticketedAt.toUtc())
            .set(INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_CHECK_AFTER, receiptCheckAfter.toUtc())
            .set(INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT, ticketedAt.toUtc())
            .where(
                INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_ID.eq(id.value),
                INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH.eq(tokenHash),
                INBOX_PUSH_DELIVERY_DEVICES.STATUS.eq(InboxPushDeviceStatus.SENDING.name),
            ).execute() == 1

    override fun claimReceiptChecks(
        now: Instant,
        nextCheckAt: Instant,
        limit: Int,
    ): List<InboxPushReceiptCheck> {
        // 잠금 읽기라서 동시에 들어온 다른 확인이 같은 행을 고르지 않는다. 다른 트랜잭션이 잠근 행(다른 확인이 잡은 행,
        // 결과를 기록 중인 행)은 기다리지 않고 건너뛴다. 기다리면 그 행 하나 때문에 영수증 확인 전체가 잠금 대기에 걸린다.
        val deviceIds =
            dsl.select(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID)
                .from(INBOX_PUSH_DELIVERY_DEVICES)
                .where(
                    INBOX_PUSH_DELIVERY_DEVICES.STATUS.eq(InboxPushDeviceStatus.TICKETED.name),
                    INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_CHECK_AFTER.le(now.toUtc()),
                ).orderBy(
                    INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_CHECK_AFTER.asc(),
                    INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.asc(),
                ).limit(limit)
                .forUpdate()
                .skipLocked()
                .fetch(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID)
                .filterNotNull()
        if (deviceIds.isEmpty()) return emptyList()

        dsl.update(INBOX_PUSH_DELIVERY_DEVICES)
            .set(INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_CHECK_AFTER, nextCheckAt.toUtc())
            .set(
                INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_ATTEMPT_COUNT,
                INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_ATTEMPT_COUNT.plus(1),
            ).set(INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT, now.toUtc())
            .where(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.`in`(deviceIds))
            .execute()

        return dsl.select(
            INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID,
            INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH,
            INBOX_PUSH_DELIVERY_DEVICES.NOTIFICATION_TOKEN_ID,
            INBOX_PUSH_DELIVERY_DEVICES.TICKET_ID,
            INBOX_PUSH_DELIVERY_DEVICES.TICKETED_AT,
            INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID,
        ).from(INBOX_PUSH_DELIVERY_DEVICES)
            .join(INBOX_PUSH_DELIVERIES)
            .on(
                INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_ID),
            ).join(INBOX_NOTIFICATIONS)
            .on(INBOX_NOTIFICATIONS.INBOX_NOTIFICATION_ID.eq(INBOX_PUSH_DELIVERIES.INBOX_NOTIFICATION_ID))
            .where(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.`in`(deviceIds))
            .orderBy(INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.asc())
            .fetch()
            .mapNotNull { row ->
                val ticketId = row[INBOX_PUSH_DELIVERY_DEVICES.TICKET_ID] ?: return@mapNotNull null
                val ticketedAt = row[INBOX_PUSH_DELIVERY_DEVICES.TICKETED_AT] ?: return@mapNotNull null
                InboxPushReceiptCheck(
                    deviceId = requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID]),
                    recipientId = MemberId(requireNotNull(row[INBOX_NOTIFICATIONS.RECIPIENT_MEMBER_ID])),
                    tokenHash = requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.DEVICE_TOKEN_HASH]),
                    tokenRegistrationId = requireNotNull(row[INBOX_PUSH_DELIVERY_DEVICES.NOTIFICATION_TOKEN_ID]),
                    ticketId = ticketId,
                    ticketedAt = ticketedAt.toInstant(ZoneOffset.UTC),
                )
            }
    }

    override fun closeReceiptCheck(
        deviceId: Long,
        status: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
    ): Boolean =
        dsl.update(INBOX_PUSH_DELIVERY_DEVICES)
            .set(INBOX_PUSH_DELIVERY_DEVICES.STATUS, status.name)
            .set(INBOX_PUSH_DELIVERY_DEVICES.ERROR_CODE, errorCode?.take(MAX_ERROR_CODE_LENGTH))
            .setNull(INBOX_PUSH_DELIVERY_DEVICES.RECEIPT_CHECK_AFTER)
            .set(INBOX_PUSH_DELIVERY_DEVICES.UPDATED_AT, now.toUtc())
            .where(
                INBOX_PUSH_DELIVERY_DEVICES.INBOX_PUSH_DELIVERY_DEVICE_ID.eq(deviceId),
                INBOX_PUSH_DELIVERY_DEVICES.STATUS.eq(InboxPushDeviceStatus.TICKETED.name),
            ).execute() == 1

    private fun claimedBy(
        id: InboxPushDeliveryId,
        claimToken: String,
    ) = DSL.and(
        INBOX_PUSH_DELIVERIES.INBOX_PUSH_DELIVERY_ID.eq(id.value),
        INBOX_PUSH_DELIVERIES.CLAIM_TOKEN.eq(claimToken),
        INBOX_PUSH_DELIVERIES.STATUS.eq(InboxPushDeliveryStatus.PROCESSING.name),
    )

    /** DATETIME(6) 에 맞춰 마이크로초로 자른다. 자르지 않으면 저장할 때와 비교할 때의 반올림이 달라질 수 있다. */
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    companion object {
        private const val RECIPIENT_CHUNK_SIZE = 500
        private const val MAX_ERROR_CODE_LENGTH = 50
        private val OPEN_STATUSES = setOf(InboxPushDeliveryStatus.PENDING, InboxPushDeliveryStatus.PROCESSING)
        private val CLAIMABLE_STATUSES = OPEN_STATUSES.map { it.name }
    }
}
