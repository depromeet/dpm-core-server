package core.persistence.expo

/**
 * 발송 요청 한 번의 결과. 호출한 쪽이 다시 보내도 되는지 판단할 수 있게 실패를 나눈다.
 * reason 은 HTTP_503, CONNECT_FAILED 같은 짧은 식별 값이며 응답 본문이나 토큰을 담지 않는다.
 */
sealed interface ExpoSendOutcome {
    /** 응답을 받았다. [tickets] 는 보낸 메시지와 순서·개수가 같다. */
    data class Tickets(
        val tickets: List<ExpoPushTicket>,
    ) : ExpoSendOutcome

    /** Expo 가 요청을 받지 않았다. 연결하지 못했거나 429·5xx 로 답했다. */
    data class NotAccepted(
        val reason: String,
    ) : ExpoSendOutcome

    /** Expo 가 요청을 거부했다(429 를 뺀 4xx). 다시 보내도 결과가 같다. */
    data class Rejected(
        val reason: String,
    ) : ExpoSendOutcome

    /** 요청은 나갔을 수 있는데 응답을 받지 못했거나 해석하지 못했다. 접수 여부를 알 수 없다. */
    data class Unknown(
        val reason: String,
    ) : ExpoSendOutcome
}

/** 영수증 조회 한 번의 결과. */
sealed interface ExpoReceiptOutcome {
    /** 응답을 받았다. 아직 없거나 이미 지워진 영수증은 [receipts] 에 없다. */
    data class Receipts(
        val receipts: Map<String, ExpoPushReceipt>,
    ) : ExpoReceiptOutcome

    data class Failed(
        val reason: String,
    ) : ExpoReceiptOutcome
}

/**
 * Expo Push 영수증.
 *
 * @property status "ok" 또는 "error". "ok" 는 FCM/APNs 가 알림을 받았다는 뜻이며 단말 수신을 보장하지 않는다.
 * @property error status 가 "error" 일 때의 details.error 값(DeviceNotRegistered 등). 없으면 null
 */
data class ExpoPushReceipt(
    val status: String,
    val error: String? = null,
)
