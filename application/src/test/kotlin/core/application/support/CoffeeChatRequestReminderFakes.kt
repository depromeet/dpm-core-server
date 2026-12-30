package core.application.support

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMeetingReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderRecord
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushOptions
import java.time.Instant

/**
 * 인메모리 처리 기록 저장소. 후보 조회 조건과 만료의 조건부 갱신을 운영 쿼리와 같은 규칙으로 흉내 낸다.
 * 신청 행은 [requests] 의 것을 그대로 읽고 바꾼다. [events] 에 쓰기 호출을 남긴다.
 * 실제 행 잠금·유니크 제약·외래키는 MySQL 통합 테스트에서 검증한다.
 */
class FakeCoffeeChatRequestReminderPersistencePort(
    private val requests: FakeCoffeeChatRequestPersistencePort,
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatRequestReminderPersistencePort {
    private val records = mutableListOf<CoffeeChatReminderRecord>()

    /** 처리 기록을 읽은 호출의 신청 ID 목록. 여러 신청을 한 번에 읽는지 볼 때 쓴다. */
    val recordQueries = mutableListOf<List<Long>>()

    /** 후보 조회 한 번에 돌려준 건수. 묶음 크기대로 나눠 읽는지 볼 때 쓴다. */
    val candidatePages = mutableListOf<Int>()

    /** 만료 후보를 읽기 직전에 부른다. 작업 하나가 통째로 실패하는 상황(DB 장애)이나 조회가 오래 걸린 상황을 만들 때 쓴다. */
    var beforeFindExpiryCandidates: () -> Unit = {}

    @Synchronized
    override fun findExpiryCandidates(
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate> {
        beforeFindExpiryCandidates()
        return page(afterId, limit) { it.status == CoffeeChatRequestStatus.PENDING && !it.responseDueAt.isAfter(now) }
    }

    @Synchronized
    override fun findPendingCandidates(
        kind: CoffeeChatReminderKind,
        requestedUntil: Instant,
        nudgedAfter: Instant?,
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate> =
        page(afterId, limit) { request ->
            val current = records.filter { it.requestId == request.id && it.roundNo == request.currentRoundNo }
            request.status == CoffeeChatRequestStatus.PENDING &&
                request.responseDueAt.isAfter(now) &&
                !request.requestedAt.isAfter(requestedUntil) &&
                current.none { it.kind == kind } &&
                (
                    nudgedAfter == null ||
                        current.none { it.kind == CoffeeChatReminderKind.NUDGE && it.processedAt.isAfter(nudgedAfter) }
                )
        }

    /** 만남 리마인드 후보를 읽기 직전에 부른다. 조회가 오래 걸려 그 사이에 시간이 흐른 상황을 만들 때 쓴다. */
    var beforeFindMeetingCandidates: () -> Unit = {}

    @Synchronized
    override fun findMeetingCandidates(
        startAfter: Instant,
        startUntil: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatMeetingReminderCandidate> {
        beforeFindMeetingCandidates()
        val startAts = requests.all().associate { it.requireId() to it }
        return page(afterId, limit) { request ->
            val startAt = request.confirmedStartAt
            request.status == CoffeeChatRequestStatus.CONFIRMED &&
                startAt != null &&
                startAt.isAfter(startAfter) &&
                !startAt.isAfter(startUntil)
        }.map { party ->
            val request = startAts.getValue(party.requestId)
            CoffeeChatMeetingReminderCandidate(
                party = party,
                roundNo = request.currentRoundNo,
                confirmedStartAt = requireNotNull(request.confirmedStartAt),
                confirmedAt = request.statusChangedAt,
            )
        }
    }

    /** 만료 갱신 직전에 부른다. 신청을 다시 읽은 뒤 갱신 사이에 상태가 바뀐 상황을 만들 때 쓴다. */
    var beforeExpire: () -> Unit = {}

    @Synchronized
    override fun expire(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean {
        events += "expire:$id"
        beforeExpire()
        val request = requests.all().firstOrNull { it.id == id } ?: return false
        if (request.status != CoffeeChatRequestStatus.PENDING || request.responseDueAt.isAfter(now)) return false
        requests.changeStatus(id, CoffeeChatRequestStatus.EXPIRED, request.responseDueAt)
        return true
    }

    @Synchronized
    override fun recordIfAbsent(
        id: CoffeeChatRequestId,
        roundNo: Int,
        kind: CoffeeChatReminderKind,
        now: Instant,
    ): Boolean {
        events += "remind:$kind:$id"
        if (records.any { it.requestId == id && it.roundNo == roundNo && it.kind == kind }) return false
        records += CoffeeChatReminderRecord(requestId = id, roundNo = roundNo, kind = kind, processedAt = now)
        return true
    }

    @Synchronized
    override fun findRecords(requestIds: Collection<CoffeeChatRequestId>): List<CoffeeChatReminderRecord> {
        recordQueries += requestIds.map { it.value }
        return records.filter { it.requestId in requestIds }
    }

    @Synchronized
    fun all(): List<CoffeeChatReminderRecord> = records.toList()

    /** 서비스를 거치지 않고 처리 기록을 넣는다. */
    @Synchronized
    fun put(
        id: CoffeeChatRequestId,
        kind: CoffeeChatReminderKind,
        processedAt: Instant,
        roundNo: Int = 1,
    ) {
        records += CoffeeChatReminderRecord(requestId = id, roundNo = roundNo, kind = kind, processedAt = processedAt)
    }

    private fun page(
        afterId: CoffeeChatRequestId?,
        limit: Int,
        matches: (CoffeeChatRequest) -> Boolean,
    ): List<CoffeeChatReminderCandidate> =
        requests
            .all()
            .filter { afterId == null || it.requireId().value > afterId.value }
            .filter(matches)
            .sortedBy { it.requireId().value }
            .take(limit)
            .map { CoffeeChatReminderCandidate(it.requireId(), it.requesterId, it.receiverId) }
            .also { candidatePages += it.size }
}

/** OS 푸시와 함께 기록한 호출 한 건. */
data class RecordedPush(
    val recipientId: MemberId,
    val draft: InboxNotificationDraft,
    val options: InboxPushOptions,
)

/**
 * 푸시와 함께 기록하는 창구의 대역. 호출을 [calls] 에 남기고 알림은 [delegate] 로 기록한다.
 * 발송 작업 생성과 "최초 기록 우선"은 MySQL 통합 테스트에서 실제 구현으로 검증한다.
 */
class RecordingInboxNotificationPushCommandUseCase(
    private val delegate: InboxNotificationCommandUseCase,
    private val calls: MutableList<RecordedPush>,
) : InboxNotificationPushCommandUseCase {
    @Synchronized
    override fun recordWithPush(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        require(notification.pushRequested) { "push delivery requires a notification with pushRequested = true" }
        calls += RecordedPush(recipientId, notification, push)
        delegate.record(recipientId, notification)
    }

    @Synchronized
    override fun recordAllWithPush(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
        push: InboxPushOptions,
    ) {
        recipientIds.distinct().forEach { recordWithPush(it, notification, push) }
    }
}
