package core.domain.notification.push.aggregate

import core.domain.notification.push.enums.InboxPushDeviceStatus

/** 발송 작업 하나의 기기별 발송 행. 기기는 토큰 원문이 아니라 해시([tokenHash])로 구분한다. */
class InboxPushDevice(
    val tokenHash: String,
    val status: InboxPushDeviceStatus,
    val attemptCount: Int,
    val ticketId: String?,
    val errorCode: String?,
)
