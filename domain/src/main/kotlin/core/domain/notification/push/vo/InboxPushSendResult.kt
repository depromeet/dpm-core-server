package core.domain.notification.push.vo

/**
 * 발송 요청 한 번의 결과. 다시 보내도 되는지를 호출한 쪽이 판단할 수 있게 실패를 나눠서 돌려준다.
 * [reason] 과 [InboxPushTicket] 의 code 는 짧은 식별 값이며 토큰이나 문구를 담지 않는다.
 */
sealed interface InboxPushSendResult {
    /** 응답을 받았다. [tickets] 는 보낸 메시지와 순서·개수가 같다. */
    data class Responded(
        val tickets: List<InboxPushTicket>,
    ) : InboxPushSendResult

    /** 공급자가 요청을 받지 않았다(연결 실패, 429, 5xx). 유효 시간 안에서 다시 보낼 수 있다. */
    data class Retryable(
        val reason: String,
    ) : InboxPushSendResult

    /** 공급자가 요청 자체를 거부했다(그 밖의 4xx). 다시 보내도 결과가 같다. */
    data class Rejected(
        val reason: String,
    ) : InboxPushSendResult

    /** 요청은 나갔을 수 있는데 응답을 받지 못했거나 해석하지 못했다. 접수 여부를 모르므로 다시 보내지 않는다. */
    data class Uncertain(
        val reason: String,
    ) : InboxPushSendResult
}

/** 메시지 한 건에 대한 공급자의 접수 결과. */
sealed interface InboxPushTicket {
    /**
     * 접수됐다. [ticketId] 로 나중에 영수증을 조회한다. 공급자가 ID 를 주지 않았으면 null 이다.
     * ID 가 없으면 접수 이후를 확인할 길이 없어 접수 불명으로 남기고 다시 보내지 않는다.
     */
    data class Accepted(
        val ticketId: String?,
    ) : InboxPushTicket

    /** 등록되지 않은 기기다. 이 토큰으로는 더 보내지 않는다. */
    data object DeviceNotRegistered : InboxPushTicket

    /** 공급자가 속도 제한으로 이 메시지를 받지 않았다. 다시 보낼 수 있다. */
    data class Throttled(
        val code: String,
    ) : InboxPushTicket

    /** 그 밖의 이유로 이 메시지를 받지 않았다. 다시 보내도 결과가 같다. */
    data class Rejected(
        val code: String,
    ) : InboxPushTicket

    /**
     * 공급자가 접수도 오류도 아닌, 알 수 없는 상태 값으로 답했다. 접수 여부를 모르므로 접수 불명으로 남기고
     * 다시 보내지 않는다. 함께 온 오류 코드는 해석하지 않는다.
     */
    data object Unrecognized : InboxPushTicket
}
