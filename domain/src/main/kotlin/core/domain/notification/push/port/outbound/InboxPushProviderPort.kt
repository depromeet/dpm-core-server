package core.domain.notification.push.port.outbound

import core.domain.notification.push.vo.InboxPushMessage
import core.domain.notification.push.vo.InboxPushReceiptResult
import core.domain.notification.push.vo.InboxPushSendResult

/**
 * 푸시 공급자(Expo) 호출 창구. 구현은 요청을 한 번만 보내고 스스로 재시도하지 않는다.
 * 재시도는 발송 작업 쪽 한 곳에서만 결정한다.
 */
interface InboxPushProviderPort {
    /** [messages] 를 한 요청으로 보낸다. 한 번에 [core.domain.notification.push.vo.InboxPushPolicy.SEND_BATCH_SIZE] 건까지. */
    fun send(messages: List<InboxPushMessage>): InboxPushSendResult

    /** 티켓 ID 로 영수증을 조회한다. */
    fun fetchReceipts(ticketIds: List<String>): InboxPushReceiptResult
}
