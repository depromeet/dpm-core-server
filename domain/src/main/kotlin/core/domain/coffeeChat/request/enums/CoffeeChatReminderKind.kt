package core.domain.coffeeChat.request.enums

/**
 * 신청 한 건의 한 회차에서 한 번만 일어나는 안내·리마인드의 종류. 처리 기록에 이름 그대로 저장하므로 이미 쓴 이름은 바꾸지 않는다.
 * 만료는 신청의 상태(EXPIRED)가 곧 처리 기록이라 여기에 없다.
 */
enum class CoffeeChatReminderKind {
    /** 신청 후 24시간 동안 응답이 없을 때 신청한 회원에게 보내는 안내. */
    NO_RESPONSE_NOTICE,

    /** 신청한 회원이 직접 실행한 콕 찌르기. 처리 시각이 찌른 시각이다. */
    NUDGE,

    /** 신청 후 48시간 동안 응답이 없을 때 응답할 회원에게 자동으로 보내는 리마인드. */
    RESPONSE_REMINDER,

    /** 확정된 약속 전날 20시(KST)의 리마인드. */
    MEETING_EVE,

    /** 확정된 약속 2시간 전의 리마인드. */
    MEETING_DAY,
    ;

    companion object {
        /** 확정된 약속에 보내는 리마인드. */
        val MEETING_KINDS: List<CoffeeChatReminderKind> = listOf(MEETING_EVE, MEETING_DAY)
    }
}
