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
                InboxPushReceiptResult.Responded(
                    outcome.receipts.mapNotNull { (ticketId, receipt) -> toReceipt(receipt)?.let { ticketId to it } }
                        .toMap(),
                )
        }

    /**
     * 오류 코드(details.error)는 status 가 error 일 때만 해석한다. status 가 ok·error 가 아니면 문서에 없는 값이라
     * 접수됐는지 알 수 없다. 오류 코드가 함께 왔더라도 그것만 믿고 다시 보내거나 토큰을 지우지 않는다.
     */
    private fun toTicket(ticket: ExpoPushTicket): InboxPushTicket =
        when (ticket.status) {
            STATUS_OK -> InboxPushTicket.Accepted(ticket.id?.takeIf { it.isNotBlank() })
            STATUS_ERROR ->
                when (val code = errorCode(ticket.details?.get("error") as? String)) {
                    ERROR_DEVICE_NOT_REGISTERED -> InboxPushTicket.DeviceNotRegistered
                    // 티켓의 status 가 error 면 Expo 가 이 메시지를 FCM/APNs 로 넘기지 않은 것이고, MessageRateExceeded 는
                    // 문서가 간격을 늘려 다시 보내라고 안내하는 오류다. 다시 보내도 중복되지 않으므로 재시도 대상으로 둔다.
                    ERROR_MESSAGE_RATE_EXCEEDED -> InboxPushTicket.Throttled(code)
                    else -> InboxPushTicket.Rejected(code)
                }
            else -> InboxPushTicket.Unrecognized
        }

    /**
     * @return 영수증의 결과. status 가 ok·error 가 아니면 null 이다. 문서에 없는 값이라 거부로 단정하지 않고
     *   영수증이 아직 없는 것처럼 다뤄 다음 확인 때 다시 본다. 보관 기간이 지나도 그대로면 확인 못 함으로 끝난다.
     */
    private fun toReceipt(receipt: ExpoPushReceipt): InboxPushReceipt? =
        when (receipt.status) {
            STATUS_OK -> InboxPushReceipt.Accepted
            STATUS_ERROR ->
                when (val code = errorCode(receipt.error)) {
                    ERROR_DEVICE_NOT_REGISTERED -> InboxPushReceipt.DeviceNotRegistered
                    else -> InboxPushReceipt.Failed(code)
                }
            else -> null
        }

    /** Expo 가 준 오류 코드를 저장·로그에 쓸 짧은 식별 값으로 줄인다. 형식이 다르면 내용을 옮기지 않는다. */
    private fun errorCode(raw: String?): String = raw?.takeIf(ERROR_CODE_PATTERN::matches) ?: ERROR_UNSPECIFIED

    companion object {
        private const val DEFAULT_SOUND = "default"
        private const val STATUS_OK = "ok"
        private const val STATUS_ERROR = "error"
        private const val ERROR_DEVICE_NOT_REGISTERED = "DeviceNotRegistered"
        private const val ERROR_MESSAGE_RATE_EXCEEDED = "MessageRateExceeded"
        private const val ERROR_UNSPECIFIED = "UNSPECIFIED"
        private val ERROR_CODE_PATTERN = Regex("^[A-Za-z0-9_]{1,50}$")
    }
}
