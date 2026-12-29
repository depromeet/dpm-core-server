package core.domain.notification.push.aggregate

import core.domain.member.vo.MemberId
import java.time.Instant

/** 영수증을 확인할 기기별 발송 행 하나. */
class InboxPushReceiptCheck(
    val deviceId: Long,
    val recipientId: MemberId,
    val tokenHash: String,
    val ticketId: String,
    val ticketedAt: Instant,
)
