package core.domain.notification.push.port.outbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.push.aggregate.InboxPushDelivery
import core.domain.notification.push.aggregate.InboxPushDevice
import core.domain.notification.push.aggregate.InboxPushReceiptCheck
import core.domain.notification.push.enums.InboxPushDeliveryStatus
import core.domain.notification.push.enums.InboxPushDeviceStatus
import core.domain.notification.push.vo.InboxPushDeliveryId
import java.time.Instant

interface InboxPushDeliveryPersistencePort {
    /**
     * 수신자의 (영역, 중복 방지 키) 알림 행 가운데 푸시를 요청한 행마다 발송 작업을 하나씩 만든다.
     * 알림을 기록한 트랜잭션 안에서 호출한다. 이미 작업이 있는 알림은 건드리지 않고 넘어간다.
     *
     * @param firstAttemptAt 처음 보낼 수 있는 시각. 즉시 발송이면 현재 시각, 예약 발송이면 예약 시각
     */
    fun createIfAbsent(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        validUntil: Instant,
        firstAttemptAt: Instant,
        createdAt: Instant,
    )

    /** 수신자의 (영역, 중복 방지 키) 알림에 달린 작업 가운데 지금 보낼 수 있는 대기 작업. */
    fun findDueIds(
        recipientIds: List<MemberId>,
        area: InboxNotificationArea,
        dedupKey: String,
        now: Instant,
    ): List<InboxPushDeliveryId>

    /**
     * 지금 처리할 작업을 다음 시도 시각이 이른 순으로 [limit] 건까지 찾는다.
     * 발송 시각이 된 대기 작업과 선점이 만료된 처리 중 작업이 대상이다.
     */
    fun findDueIds(
        now: Instant,
        limit: Int,
    ): List<InboxPushDeliveryId>

    /**
     * 작업을 선점한다. 발송 시각이 된 대기 작업이거나 선점이 만료된 처리 중 작업일 때만 성공한다.
     * 조건 확인과 상태 변경을 한 문장으로 해 여러 실행자가 동시에 불러도 하나만 성공한다.
     * 성공하면 시도 횟수를 하나 올리고 선점 만료 시각을 [claimedUntil] 로 둔다.
     *
     * @return 선점했으면 그 작업, 아니면 null(다른 실행자가 처리 중이거나 이미 끝났거나 지워진 작업)
     */
    fun claim(
        id: InboxPushDeliveryId,
        claimToken: String,
        now: Instant,
        claimedUntil: Instant,
    ): InboxPushDelivery?

    /**
     * 이 선점이 아직 유효한지 확인하고 작업 행을 잠근다. 결과를 기록하는 트랜잭션의 첫 단계로 호출한다.
     * 선점이 만료돼 다른 실행자가 이어받았거나 작업이 지워졌으면 false 다.
     */
    fun holdsClaim(
        id: InboxPushDeliveryId,
        claimToken: String,
    ): Boolean

    /** 선점한 작업을 끝낸다. 선점이 유효하지 않으면 아무것도 바꾸지 않고 false 를 돌려준다. */
    fun finish(
        id: InboxPushDeliveryId,
        claimToken: String,
        status: InboxPushDeliveryStatus,
        now: Instant,
    ): Boolean

    /** 선점을 풀고 [nextAttemptAt] 에 다시 시도하도록 대기 상태로 돌린다. */
    fun reschedule(
        id: InboxPushDeliveryId,
        claimToken: String,
        nextAttemptAt: Instant,
        now: Instant,
    ): Boolean

    fun findDevices(id: InboxPushDeliveryId): List<InboxPushDevice>

    /**
     * 요청 직전에 기기별 행을 SENDING 으로 남긴다. 처음 보내는 기기는 행을 만들고, 재시도 대기 중인 기기는 상태를 바꾼다.
     * 어느 쪽이든 기기별 시도 횟수를 하나 올린다.
     */
    fun markSending(
        id: InboxPushDeliveryId,
        tokenHashes: Collection<String>,
        now: Instant,
    )

    /**
     * [from] 상태인 기기별 행을 [to] 로 바꾼다.
     *
     * @param tokenHashes null 이면 작업의 모든 기기가 대상이다.
     * @return 바뀐 행 수
     */
    fun transitionDevices(
        id: InboxPushDeliveryId,
        from: InboxPushDeviceStatus,
        to: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
        tokenHashes: Collection<String>? = null,
    ): Int

    /**
     * SENDING 인 기기를 접수(TICKETED)로 바꾸고 티켓과 첫 영수증 확인 시각을 남긴다.
     *
     * @param receiptCheckAfter 티켓 ID 가 없어 영수증을 확인할 수 없으면 null
     */
    fun markTicketed(
        id: InboxPushDeliveryId,
        tokenHash: String,
        ticketId: String?,
        ticketedAt: Instant,
        receiptCheckAfter: Instant?,
    ): Boolean

    /**
     * 영수증 확인 시각이 지난 접수 행을 [limit] 건까지 잡고, 다음 확인 시각을 [nextCheckAt] 으로 미룬다.
     * 이번 확인이 실패하거나 영수증이 아직 없으면 [nextCheckAt] 에 다시 대상이 된다.
     */
    fun claimReceiptChecks(
        now: Instant,
        nextCheckAt: Instant,
        limit: Int,
    ): List<InboxPushReceiptCheck>

    /** 접수(TICKETED) 상태인 행의 영수증 확인을 [status] 로 끝낸다. 이미 끝난 행은 바꾸지 않는다. */
    fun closeReceiptCheck(
        deviceId: Long,
        status: InboxPushDeviceStatus,
        errorCode: String?,
        now: Instant,
    ): Boolean
}
