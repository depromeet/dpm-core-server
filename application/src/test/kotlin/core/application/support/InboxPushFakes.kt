package core.application.support

import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.push.aggregate.InboxPushDelivery
import core.domain.notification.push.aggregate.InboxPushDevice
import core.domain.notification.push.aggregate.InboxPushReceiptCheck
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.port.outbound.InboxPushDeliveryPersistencePort
import core.domain.notification.push.port.outbound.InboxPushProviderPort
import core.domain.notification.push.port.outbound.InboxPushSendGuard
import core.domain.notification.push.vo.InboxPushDeliveryId
import core.domain.notification.push.vo.InboxPushMessage
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import core.domain.notification.vo.NotificationTokenId
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * 알림 기록 창구의 인메모리 구현. 발송 작업 가짜 포트가 (수신자, 영역, 중복 방지 키)로 알림 행을 다시 찾을 수 있게
 * 키와 함께 보관한다. 실제 중복 무시와 트랜잭션 참여는 MySQL 통합 테스트에서 검증한다.
 */
class FakeInboxPushNotificationStore : InboxNotificationCommandUseCase {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, Row>()

    @Synchronized
    override fun record(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
    ) = recordAll(listOf(recipientId), notification)

    @Synchronized
    override fun recordAll(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
    ) {
        recipientIds.distinct().forEach { recipientId ->
            if (find(listOf(recipientId), notification.area, notification.dedupKey).isNotEmpty()) return@forEach
            val id = sequence.incrementAndGet()
            rows[id] = Row(InboxNotificationId(id), recipientId, notification)
        }
    }

    @Synchronized
    fun find(
        recipientIds: Collection<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
    ): List<Row> =
        rows.values.filter {
            it.recipientId in recipientIds && it.draft.area == area && it.draft.dedupKey == dedupKey
        }

    @Synchronized
    fun byId(id: InboxNotificationId): Row? = rows[id.value]

    @Synchronized
    fun all(): List<Row> = rows.values.toList()

    data class Row(
        val id: InboxNotificationId,
        val recipientId: MemberId,
        val draft: InboxNotificationDraft,
    )
}

/**
 * 발송 작업 인메모리 포트. 선점 조건, 선점 토큰 확인, 기기별 상태 전이를 운영 쿼리와 같은 규칙으로 흉내 낸다.
 * 실제 행 잠금과 동시 선점, 외래키 삭제 연쇄는 MySQL 통합 테스트에서 검증한다.
 */
class FakeInboxPushDeliveryPersistencePort(
    private val notifications: FakeInboxPushNotificationStore,
) : InboxPushDeliveryPersistencePort {
    private val deliverySequence = AtomicLong(0)
    private val deviceSequence = AtomicLong(0)
    private val deliveries = linkedMapOf<Long, DeliveryRow>()
    private val devices = linkedMapOf<Long, DeviceRow>()

    /** 결과 기록 트랜잭션이 실패하는 상황을 흉내 낸다. 남은 횟수만큼 [holdsClaim] 이 예외를 던진다. */
    @Volatile var recordFailures = 0

    /** [holdsClaim] 이 불릴 때마다 먼저 실행한다. 결과를 기록하기 직전에 벌어지는 일을 끼워 넣을 때 쓴다. */
    @Volatile var beforeHoldsClaim: (() -> Unit)? = null

    /** [renewClaim] 이 불릴 때마다 먼저 실행한다. 묶음 사이에 벌어지는 일을 끼워 넣을 때 쓴다. */
    @Volatile var beforeRenewClaim: (() -> Unit)? = null

    /** [markSending] 이 끝날 때마다 실행한다. 준비를 마친 뒤 보내기 직전에 벌어지는 일을 끼워 넣을 때 쓴다. */
    @Volatile var afterMarkSending: (() -> Unit)? = null

    /** 이 작업은 선점할 때 예외를 던진다. */
    val brokenIds = mutableSetOf<InboxPushDeliveryId>()

    /** 남은 횟수만큼 [closeReceiptCheck] 가 예외를 던진다. */
    @Volatile var receiptCloseFailures = 0

    @Synchronized
    override fun createIfAbsent(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        validUntil: Instant,
        firstAttemptAt: Instant,
        createdAt: Instant,
    ) {
        notifications.find(recipientIds, area, dedupKey)
            .filter { it.draft.pushRequested }
            .filter { row -> deliveries.values.none { it.notificationId == row.id } }
            .forEach { row ->
                val id = deliverySequence.incrementAndGet()
                deliveries[id] =
                    DeliveryRow(
                        id = InboxPushDeliveryId(id),
                        notificationId = row.id,
                        status = InboxPushDeliveryStatus.PENDING,
                        validUntil = validUntil,
                        nextAttemptAt = firstAttemptAt,
                        attemptCount = 0,
                        claimToken = null,
                    )
            }
    }

    @Synchronized
    override fun findDueIds(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        now: Instant,
    ): List<InboxPushDeliveryId> {
        val notificationIds = notifications.find(recipientIds, area, dedupKey).map { it.id }
        return deliveries.values
            .filter { it.notificationId in notificationIds }
            .filter { it.status == InboxPushDeliveryStatus.PENDING && !it.nextAttemptAt.isAfter(now) }
            .map { it.id }
    }

    @Synchronized
    override fun findDueIds(
        now: Instant,
        limit: Int,
    ): List<InboxPushDeliveryId> =
        deliveries.values
            .filter { it.status in OPEN_STATUSES && !it.nextAttemptAt.isAfter(now) }
            .sortedWith(compareBy<DeliveryRow> { it.nextAttemptAt }.thenBy { it.id.value })
            .take(limit)
            .map { it.id }

    @Synchronized
    override fun claim(
        id: InboxPushDeliveryId,
        claimToken: String,
        now: Instant,
        claimedUntil: Instant,
    ): InboxPushDelivery? {
        check(id !in brokenIds) { "선점 실패를 흉내 냅니다" }
        val row = deliveries[id.value] ?: return null
        if (row.status !in OPEN_STATUSES || row.nextAttemptAt.isAfter(now)) return null
        val notification = notifications.byId(row.notificationId) ?: return null
        val claimed =
            row.copy(
                status = InboxPushDeliveryStatus.PROCESSING,
                claimToken = claimToken,
                nextAttemptAt = claimedUntil,
                attemptCount = row.attemptCount + 1,
            )
        deliveries[id.value] = claimed
        return InboxPushDelivery(
            id = id,
            inboxNotificationId = row.notificationId,
            recipientId = notification.recipientId,
            area = notification.draft.area,
            type = notification.draft.type,
            target = notification.draft.target,
            title = notification.draft.title,
            body = notification.draft.body,
            validUntil = row.validUntil,
            attemptCount = claimed.attemptCount,
            claimToken = claimToken,
        )
    }

    @Synchronized
    override fun holdsClaim(
        id: InboxPushDeliveryId,
        claimToken: String,
    ): Boolean {
        beforeHoldsClaim?.invoke()
        if (recordFailures > 0) {
            recordFailures--
            error("결과 기록 실패를 흉내 냅니다")
        }
        return claimed(id, claimToken) != null
    }

    @Synchronized
    override fun renewClaim(
        id: InboxPushDeliveryId,
        claimToken: String,
        now: Instant,
        claimedUntil: Instant,
    ): Boolean {
        beforeRenewClaim?.invoke()
        val row = claimed(id, claimToken) ?: return false
        deliveries[id.value] = row.copy(nextAttemptAt = claimedUntil)
        return true
    }

    @Synchronized
    override fun finish(
        id: InboxPushDeliveryId,
        claimToken: String,
        status: InboxPushDeliveryStatus,
        now: Instant,
    ): Boolean {
        require(status !in OPEN_STATUSES)
        val row = claimed(id, claimToken) ?: return false
        deliveries[id.value] = row.copy(status = status, claimToken = null)
        return true
    }

    @Synchronized
    override fun reschedule(
        id: InboxPushDeliveryId,
        claimToken: String,
        nextAttemptAt: Instant,
        now: Instant,
    ): Boolean {
        val row = claimed(id, claimToken) ?: return false
        deliveries[id.value] =
            row.copy(status = InboxPushDeliveryStatus.PENDING, claimToken = null, nextAttemptAt = nextAttemptAt)
        return true
    }

    @Synchronized
    override fun postpone(
        id: InboxPushDeliveryId,
        now: Instant,
        delayAfter: (attemptCount: Int) -> Duration,
    ): Boolean {
        val row = deliveries[id.value] ?: return false
        if (row.status !in OPEN_STATUSES || row.nextAttemptAt.isAfter(now)) return false
        deliveries[id.value] = row.copy(nextAttemptAt = now.plus(delayAfter(row.attemptCount)))
        return true
    }

    @Synchronized
    override fun findDevices(id: InboxPushDeliveryId): List<InboxPushDevice> =
        devices.values.filter { it.deliveryId == id }.map {
            InboxPushDevice(
                tokenHash = it.tokenHash,
                status = it.status,
                attemptCount = it.attemptCount,
                ticketId = it.ticketId,
                errorCode = it.errorCode,
            )
        }

    @Synchronized
    override fun markSending(
        id: InboxPushDeliveryId,
        tokenRegistrations: Map<String, Long>,
        now: Instant,
    ) {
        tokenRegistrations.forEach { (hash, registrationId) ->
            val existing = devices.values.firstOrNull { it.deliveryId == id && it.tokenHash == hash }
            if (existing == null) {
                val deviceId = deviceSequence.incrementAndGet()
                devices[deviceId] =
                    DeviceRow(
                        id = deviceId,
                        deliveryId = id,
                        tokenHash = hash,
                        tokenRegistrationId = registrationId,
                        status = InboxPushDeviceStatus.SENDING,
                        attemptCount = 1,
                    )
            } else {
                devices[existing.id] =
                    existing.copy(
                        tokenRegistrationId = registrationId,
                        status = InboxPushDeviceStatus.SENDING,
                        attemptCount = existing.attemptCount + 1,
                        errorCode = null,
                    )
            }
        }
        afterMarkSending?.invoke()
    }

    @Synchronized
    override fun transitionDevices(
        id: InboxPushDeliveryId,
        from: InboxPushDeviceStatus,
        to: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
        tokenHashes: Collection<String>?,
    ): Int {
        val targets =
            devices.values.filter {
                it.deliveryId == id && it.status == from && (tokenHashes == null || it.tokenHash in tokenHashes)
            }
        targets.forEach { devices[it.id] = it.copy(status = to, errorCode = errorCode) }
        return targets.size
    }

    @Synchronized
    override fun markTicketed(
        id: InboxPushDeliveryId,
        tokenHash: String,
        ticketId: String,
        ticketedAt: Instant,
        receiptCheckAfter: Instant,
    ): Boolean {
        val row =
            devices.values.firstOrNull {
                it.deliveryId == id && it.tokenHash == tokenHash && it.status == InboxPushDeviceStatus.SENDING
            } ?: return false
        devices[row.id] =
            row.copy(
                status = InboxPushDeviceStatus.TICKETED,
                ticketId = ticketId,
                errorCode = null,
                ticketedAt = ticketedAt,
                receiptCheckAfter = receiptCheckAfter,
            )
        return true
    }

    @Synchronized
    override fun claimReceiptChecks(
        now: Instant,
        nextCheckAt: Instant,
        limit: Int,
    ): List<InboxPushReceiptCheck> =
        devices.values
            .filter { it.status == InboxPushDeviceStatus.TICKETED }
            .filter { it.receiptCheckAfter?.isAfter(now) == false }
            .sortedWith(compareBy<DeviceRow> { it.receiptCheckAfter }.thenBy { it.id })
            .take(limit)
            .map { row ->
                devices[row.id] =
                    row.copy(receiptCheckAfter = nextCheckAt, receiptAttemptCount = row.receiptAttemptCount + 1)
                val notificationId = deliveries.getValue(row.deliveryId.value).notificationId
                InboxPushReceiptCheck(
                    deviceId = row.id,
                    recipientId = notifications.byId(notificationId)!!.recipientId,
                    tokenHash = row.tokenHash,
                    tokenRegistrationId = row.tokenRegistrationId,
                    ticketId = row.ticketId!!,
                    ticketedAt = row.ticketedAt!!,
                )
            }

    @Synchronized
    override fun closeReceiptCheck(
        deviceId: Long,
        status: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
    ): Boolean {
        if (receiptCloseFailures > 0) {
            receiptCloseFailures--
            error("영수증 결과 기록 실패를 흉내 냅니다")
        }
        val row = devices[deviceId]?.takeIf { it.status == InboxPushDeviceStatus.TICKETED } ?: return false
        devices[deviceId] = row.copy(status = status, errorCode = errorCode, receiptCheckAfter = null)
        return true
    }

    @Synchronized
    fun deliveries(): List<DeliveryRow> = deliveries.values.toList()

    @Synchronized
    fun delivery(id: InboxPushDeliveryId): DeliveryRow = deliveries.getValue(id.value)

    @Synchronized
    fun devices(): List<DeviceRow> = devices.values.toList()

    @Synchronized
    fun device(tokenHash: String): DeviceRow = devices.values.single { it.tokenHash == tokenHash }

    private fun claimed(
        id: InboxPushDeliveryId,
        claimToken: String,
    ): DeliveryRow? =
        deliveries[id.value]?.takeIf { it.status == InboxPushDeliveryStatus.PROCESSING && it.claimToken == claimToken }

    data class DeliveryRow(
        val id: InboxPushDeliveryId,
        val notificationId: InboxNotificationId,
        val status: InboxPushDeliveryStatus,
        val validUntil: Instant,
        val nextAttemptAt: Instant,
        val attemptCount: Int,
        val claimToken: String?,
    )

    data class DeviceRow(
        val id: Long,
        val deliveryId: InboxPushDeliveryId,
        val tokenHash: String,
        val tokenRegistrationId: Long,
        val status: InboxPushDeviceStatus,
        val attemptCount: Int,
        val ticketId: String? = null,
        val errorCode: String? = null,
        val ticketedAt: Instant? = null,
        val receiptCheckAfter: Instant? = null,
        val receiptAttemptCount: Int = 0,
    )

    companion object {
        private val OPEN_STATUSES = setOf(InboxPushDeliveryStatus.PENDING, InboxPushDeliveryStatus.PROCESSING)
    }
}

/** 푸시 토큰 인메모리 포트. 발송 경로가 쓰는 조회·삭제만 운영 쿼리와 같은 규칙으로 구현한다. */
class FakeNotificationTokenPort : NotificationPersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, NotificationToken>()

    /** @return 새로 만든 등록 행의 ID */
    @Synchronized
    fun register(
        memberId: MemberId,
        token: String,
    ): Long = save(NotificationToken.create(memberId, token)).id!!.value

    @Synchronized
    fun tokensOf(memberId: MemberId): List<String> = findByMemberId(memberId).map { it.token }

    @Synchronized
    override fun save(notificationToken: NotificationToken): NotificationToken {
        val id = sequence.incrementAndGet()
        val saved =
            NotificationToken(
                id = NotificationTokenId(id),
                memberId = notificationToken.memberId,
                token = notificationToken.token,
            )
        rows[id] = saved
        return saved
    }

    @Synchronized
    override fun findByMemberId(memberId: MemberId): List<NotificationToken> =
        rows.values.filter { it.memberId == memberId }

    @Synchronized
    override fun findByMemberIdAndToken(
        memberId: MemberId,
        token: String,
    ): NotificationToken? = rows.values.firstOrNull { it.memberId == memberId && it.token == token }

    @Synchronized
    override fun deleteByToken(token: String) {
        rows.values.removeIf { it.token == token }
    }

    @Synchronized
    override fun deleteByTokenExceptMember(
        token: String,
        memberId: MemberId,
    ) {
        rows.values.removeIf { it.token == token && it.memberId != memberId }
    }

    @Synchronized
    override fun deleteByMemberIdAndToken(
        memberId: MemberId,
        token: String,
    ) {
        rows.values.removeIf { it.memberId == memberId && it.token == token }
    }

    @Synchronized
    override fun deleteByIdAndMemberId(
        id: NotificationTokenId,
        memberId: MemberId,
    ): Int {
        val row = rows[id.value]?.takeIf { it.memberId == memberId } ?: return 0
        rows.remove(row.id!!.value)
        return 1
    }

    @Synchronized
    override fun deleteByMemberId(memberId: MemberId) {
        rows.values.removeIf { it.memberId == memberId }
    }

    @Synchronized
    override fun findById(id: NotificationTokenId): NotificationToken? = rows[id.value]

    @Synchronized
    override fun findTokensForRecipients(memberIds: List<MemberId>): List<String> =
        rows.values
            .filter { it.memberId in memberIds }
            .map { it.token }
            .distinct()
            .filter { token -> rows.values.none { it.token == token && it.memberId !in memberIds } }

    @Synchronized
    override fun findByMemberIdIn(memberIds: List<MemberId>): List<NotificationToken> =
        rows.values.filter { it.memberId in memberIds }
}

/**
 * 가짜 푸시 공급자. 실제 Expo 로는 아무것도 보내지 않는다.
 * 토큰별 티켓이나 요청 전체의 결과를 정해 두고, 받은 요청을 기록한다.
 */
class FakeInboxPushProvider : InboxPushProviderPort {
    /** 받은 발송 요청. 요청 한 번이 한 항목이다. */
    val sendRequests = mutableListOf<List<InboxPushMessage>>()
    val receiptRequests = mutableListOf<List<String>>()

    /** 토큰별 티켓. 정하지 않은 토큰은 접수된 것으로 답한다. */
    val tickets = mutableMapOf<String, InboxPushTicket>()

    /** null 이 아니면 요청 전체를 이 결과로 답한다. */
    @Volatile var sendResult: InboxPushSendResult? = null

    /** 요청을 받은 뒤 답하기 직전에 실행한다. 전송 중에 벌어지는 일을 끼워 넣을 때 쓴다. */
    @Volatile var duringSend: (() -> Unit)? = null

    val receipts = mutableMapOf<String, InboxPushReceipt>()

    @Volatile var receiptResult: InboxPushReceiptResult? = null

    val sentTokens: List<String>
        @Synchronized get() = sendRequests.flatten().map { it.token }

    override fun send(messages: List<InboxPushMessage>): InboxPushSendResult {
        synchronized(this) { sendRequests += messages }
        duringSend?.invoke()
        return sendResult
            ?: InboxPushSendResult.Responded(
                messages.map { tickets[it.token] ?: InboxPushTicket.Accepted("ticket-${it.token}") },
            )
    }

    override fun fetchReceipts(ticketIds: List<String>): InboxPushReceiptResult {
        synchronized(this) { receiptRequests += ticketIds }
        return receiptResult ?: InboxPushReceiptResult.Responded(receipts.filterKeys { it in ticketIds })
    }

    @Synchronized
    fun reset() {
        sendRequests.clear()
        receiptRequests.clear()
        tickets.clear()
        receipts.clear()
        sendResult = null
        duringSend = null
        receiptResult = null
    }
}

/** 영역 하나의 발송 직전 재검사를 흉내 낸다. */
class FakeInboxPushSendGuard(
    override val area: InboxNotificationArea,
    @Volatile var sendable: Boolean = true,
) : InboxPushSendGuard {
    val calls = mutableListOf<Pair<MemberId, InboxNotificationTarget>>()

    /** null 이 아니면 재검사가 이 예외로 끝난다. 원본 조회가 실패하는 상황이다. */
    @Volatile var failure: RuntimeException? = null

    /**
     * 재검사가 불릴 때마다 먼저 실행한다. 재검사는 준비 트랜잭션 안에서 작업을 읽은 뒤, 토큰을 조회하기 전에 불리므로
     * 그사이에 벌어지는 일을 끼워 넣을 때 쓴다.
     */
    @Volatile var beforeCheck: (() -> Unit)? = null

    @Synchronized
    override fun canSend(
        recipientId: MemberId,
        type: String,
        target: InboxNotificationTarget,
    ): Boolean {
        beforeCheck?.invoke()
        calls += recipientId to target
        failure?.let { throw it }
        return sendable
    }
}

object InboxPushTestSupport {
    /**
     * 회원 포트 목. 발송 경로가 쓰는 탈퇴·삭제 확인만 답한다. [withdrawn] 에 든 회원은 탈퇴·삭제된 것으로 본다.
     * 실제 조건(삭제 시각, 탈퇴 상태)은 MySQL 통합 테스트에서 검증한다.
     */
    fun members(withdrawn: Set<Long> = emptySet()): MemberPersistencePort =
        mock(MemberPersistencePort::class.java).also { members ->
            given(members.isLoginAvailable(anyLong())).willAnswer { it.getArgument<Long>(0) !in withdrawn }
        }

    /** 스프링 없이 쓰는 트랜잭션 템플릿. 콜백을 그대로 실행한다. */
    fun transactionTemplate(manager: PlatformTransactionManager = transactionManager()): TransactionTemplate =
        TransactionTemplate(manager)

    /** 트랜잭션을 몇 번 열었는지 세고 싶을 때 따로 만들어 [transactionTemplate] 에 넘긴다. */
    fun transactionManager(): PlatformTransactionManager =
        mock(PlatformTransactionManager::class.java).also { manager ->
            given(manager.getTransaction(any())).willReturn(SimpleTransactionStatus())
        }
}
