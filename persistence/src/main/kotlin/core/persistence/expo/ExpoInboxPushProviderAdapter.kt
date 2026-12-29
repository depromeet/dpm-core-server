package core.persistence.expo

import core.domain.notification.aggregate.NotificationExpoMessage
import core.domain.notification.push.port.outbound.InboxPushProviderPort
import core.domain.notification.push.vo.InboxPushMessage
import core.domain.notification.push.vo.InboxPushReceipt
import core.domain.notification.push.vo.InboxPushReceiptResult
import core.domain.notification.push.vo.InboxPushSendResult
import core.domain.notification.push.vo.InboxPushTicket
import org.springframework.stereotype.Component

/**
 * 알림함 푸시를 기존 Expo 연동([ExpoPushClient])으로 보내고 기기별 결과를 도메인 결과로 옮긴다.
 *
 * 공지·출석·롤링페이퍼가 쓰는 기존 발송 메서드는 그대로 두고, 결과를 분류해 돌려주는 메서드만 쓴다.
 * 요청은 한 번만 보낸다. 재시도는 발송 작업 쪽에서만 결정한다.
 */
@Component
class ExpoInboxPushProviderAdapter(
    private val expoPushClient: ExpoPushClient,
) : InboxPushProviderPort {
    override fun send(messages: List<InboxPushMessage>): InboxPushSendResult {
        val expoMessages =
            messages.map { message ->
                NotificationExpoMessage(
                    to = message.token,
                    title = message.title,
                    body = message.body,
                    data = message.data,
                    priority = ExpoPriority.NORMAL.value,
                    sound = DEFAULT_SOUND,
                    // 유효 시간이 지난 뒤에는 FCM/APNs 가 보관하던 알림도 단말에 전달하지 않게 한다.
                    expiration = message.expiresAt.epochSecond,
                )
            }
        return when (val outcome = expoPushClient.sendForOutcome(expoMessages)) {
            is ExpoSendOutcome.Tickets -> InboxPushSendResult.Responded(outcome.tickets.map(::toTicket))
            is ExpoSendOutcome.NotAccepted -> InboxPushSendResult.Retryable(outcome.reason)
            is ExpoSendOutcome.Rejected -> InboxPushSendResult.Rejected(outcome.reason)
            is ExpoSendOutcome.Unknown -> InboxPushSendResult.Uncertain(outcome.reason)
        }
    }

    override fun fetchReceipts(ticketIds: List<String>): InboxPushReceiptResult =
        when (val outcome = expoPushClient.fetchReceipts(ticketIds)) {
            is ExpoReceiptOutcome.Failed -> InboxPushReceiptResult.Failed(outcome.reason)
            is ExpoReceiptOutcome.Receipts ->
                InboxPushReceiptResult.Responded(outcome.receipts.mapValues { (_, receipt) -> toReceipt(receipt) })
        }

    private fun toTicket(ticket: ExpoPushTicket): InboxPushTicket {
        if (ticket.status == STATUS_OK) return InboxPushTicket.Accepted(ticket.id?.takeIf { it.isNotBlank() })
        return when (val code = errorCode(ticket.details?.get("error") as? String)) {
            ERROR_DEVICE_NOT_REGISTERED -> InboxPushTicket.DeviceNotRegistered
            // 티켓 단계의 속도 제한은 Expo 가 이 메시지를 받지 않은 것이라 다시 보낼 수 있다.
            ERROR_MESSAGE_RATE_EXCEEDED -> InboxPushTicket.Throttled(code)
            else -> InboxPushTicket.Rejected(code)
        }
    }

    private fun toReceipt(receipt: ExpoPushReceipt): InboxPushReceipt {
        if (receipt.status == STATUS_OK) return InboxPushReceipt.Accepted
        return when (val code = errorCode(receipt.error)) {
            ERROR_DEVICE_NOT_REGISTERED -> InboxPushReceipt.DeviceNotRegistered
            else -> InboxPushReceipt.Failed(code)
        }
    }

    /** Expo 가 준 오류 코드를 저장·로그에 쓸 짧은 식별 값으로 줄인다. 형식이 다르면 내용을 옮기지 않는다. */
    private fun errorCode(raw: String?): String = raw?.takeIf(ERROR_CODE_PATTERN::matches) ?: ERROR_UNSPECIFIED

    companion object {
        private const val DEFAULT_SOUND = "default"
        private const val STATUS_OK = "ok"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DeviceNotRegistered"
        private const val ERROR_MESSAGE_RATE_EXCEEDED = "MessageRateExceeded"
        private const val ERROR_UNSPECIFIED = "UNSPECIFIED"
        private val ERROR_CODE_PATTERN = Regex("^[A-Za-z0-9_]{1,50}$")
    }
}
