package core.domain.notification.push.vo

/** 영수증 조회 한 번의 결과. 조회는 읽기라서 실패하면 언제든 다시 해도 된다. */
sealed interface InboxPushReceiptResult {
    /** 응답을 받았다. 아직 만들어지지 않았거나 이미 지워진 영수증은 [receipts] 에 없다. */
    data class Responded(
        val receipts: Map<String, InboxPushReceipt>,
    ) : InboxPushReceiptResult

    data class Failed(
        val reason: String,
    ) : InboxPushReceiptResult
}

/** 티켓 한 건의 영수증. */
sealed interface InboxPushReceipt {
    /** 공급자가 FCM/APNs 에 넘기는 데 성공했다. 단말이 받았다는 보장은 아니다. */
    data object Accepted : InboxPushReceipt

    /** FCM/APNs 가 등록되지 않은 기기라고 답했다. */
    data object DeviceNotRegistered : InboxPushReceipt

    data class Failed(
        val code: String,
    ) : InboxPushReceipt
}
