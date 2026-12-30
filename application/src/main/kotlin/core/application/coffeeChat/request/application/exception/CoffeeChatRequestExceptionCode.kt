package core.application.coffeeChat.request.application.exception

import core.application.common.exception.ExceptionCode
import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import org.springframework.http.HttpStatus

/**
 * 커피챗 신청 오류 코드.
 * 400 은 요청 본문만 고치면 되는 입력 오류, 404·409 는 상대나 신청의 지금 상태 때문에 받을 수 없는 경우다.
 * 403 은 신청의 당사자이지만 그 행동을 할 차례나 자격이 아닌 경우다. 당사자가 아닌 회원에게는 신청이 있는지조차
 * 알려 주지 않도록 없는 신청과 같은 404-02 로 답한다.
 */
enum class CoffeeChatRequestExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_STORY(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-01", "이야기는 1자 이상 300자 이하로 입력해야 합니다"),
    INVALID_PROPOSED_TIME_FORMAT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REQUEST-400-02",
        "제안 일시는 UTC 오프셋을 포함한 ISO-8601 형식이어야 합니다",
    ),
    PROPOSED_TIME_NOT_HALF_HOUR_UNIT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REQUEST-400-03",
        "제안 일시는 30분 단위로 입력해야 합니다",
    ),
    DUPLICATED_PROPOSED_TIME(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-04", "두 제안 일시는 서로 달라야 합니다"),
    PROPOSED_TIME_NOT_FUTURE(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-05", "제안 일시는 현재보다 뒤여야 합니다"),
    INVALID_PLACE(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-06", "장소 이름과 주소를 확인해 주세요"),
    INVALID_PLACE_MAP_URL(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REQUEST-400-07",
        "장소 지도 링크는 http 또는 https 주소여야 하며 오픈채팅 링크는 넣을 수 없습니다",
    ),
    INVALID_OPEN_CHAT_URL(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REQUEST-400-08",
        "오픈채팅 링크는 https://open.kakao.com/ 으로 시작하는 주소여야 합니다",
    ),
    INVALID_REQUEST_KEY(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-09", "요청 키는 UUID 형식이어야 합니다"),
    SELF_REQUEST(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_REQUEST-400-10", "본인에게는 커피챗을 신청할 수 없습니다"),
    INVALID_REJECT_REASON(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_REQUEST-400-11",
        "직접 입력한 거절 사유는 1자 이상 300자 이하여야 하며, 다른 사유에는 사유 글을 함께 보낼 수 없습니다",
    ),
    NOT_CURRENT_RESPONDER(
        HttpStatus.FORBIDDEN,
        "COFFEE_CHAT_REQUEST-403-01",
        "지금 이 신청에 응답할 차례가 아닙니다",
    ),
    NOT_REQUESTER(HttpStatus.FORBIDDEN, "COFFEE_CHAT_REQUEST-403-02", "신청한 회원만 철회할 수 있습니다"),
    NUDGE_NOT_REQUESTER(HttpStatus.FORBIDDEN, "COFFEE_CHAT_REQUEST-403-03", "신청한 회원만 콕 찌를 수 있습니다"),
    TARGET_NOT_ELIGIBLE(HttpStatus.NOT_FOUND, "COFFEE_CHAT_REQUEST-404-01", "커피챗을 신청할 수 없는 상대입니다"),
    REQUEST_NOT_FOUND(HttpStatus.NOT_FOUND, "COFFEE_CHAT_REQUEST-404-02", "커피챗 신청을 찾을 수 없습니다"),
    TARGET_CLOSED(HttpStatus.CONFLICT, "COFFEE_CHAT_REQUEST-409-01", "상대가 지금은 커피챗 신청을 받지 않습니다"),
    SENT_PENDING_LIMIT_REACHED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-02",
        "응답을 기다리는 신청은 3건까지 보낼 수 있습니다",
    ),
    ALREADY_PENDING_TO_TARGET(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-03",
        "이 상대에게 보낸 신청이 아직 응답을 기다리고 있습니다",
    ),
    REAPPLY_COOLDOWN(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-04",
        "거절되거나 만료된 뒤 7일 동안은 같은 상대에게 다시 신청할 수 없습니다",
    ),
    OUT_OF_AVAILABLE_TIME(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-05",
        "상대가 가능한 시간이 아닌 일시가 있습니다",
    ),
    REQUEST_KEY_REUSED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-06",
        "같은 요청 키로 내용이 다른 신청이 이미 접수되었습니다",
    ),
    REQUEST_EXPIRED(HttpStatus.CONFLICT, "COFFEE_CHAT_REQUEST-409-07", "응답 기한이 지난 신청입니다"),
    ALREADY_PROCESSED(HttpStatus.CONFLICT, "COFFEE_CHAT_REQUEST-409-08", "이미 처리된 신청입니다"),
    NOT_OFFERED_TIME(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-09",
        "지금 제안된 후보 일시가 아닙니다",
    ),
    OFFERED_TIME_PASSED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-10",
        "이미 지난 후보 일시로는 확정할 수 없습니다",
    ),
    COUNTERPART_NOT_ELIGIBLE(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-11",
        "상대가 지금은 커피챗을 진행할 수 없는 회원이라 확정할 수 없습니다",
    ),
    SCHEDULE_CONFLICT(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-12",
        "선택한 일시에 이미 확정된 커피챗이 있어 확정할 수 없습니다",
    ),
    NUDGE_TOO_EARLY(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-13",
        "신청 후 48시간이 지나야 콕 찌를 수 있습니다",
    ),
    ALREADY_NUDGED(HttpStatus.CONFLICT, "COFFEE_CHAT_REQUEST-409-14", "이미 콕 찌른 신청입니다"),
    REQUESTER_BUSINESS_CARD_NOT_REGISTERED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-15",
        "명함을 등록해야 커피챗을 신청할 수 있습니다",
    ),
    PROPOSED_TIME_SCHEDULE_CONFLICT(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_REQUEST-409-16",
        "제안 일시에 신청자 또는 상대의 확정된 커피챗이 이미 있어 신청할 수 없습니다",
    ),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message

    companion object {
        /** 도메인이 알려 준 입력 규칙 위반에 대응하는 오류 코드. */
        fun of(violation: CoffeeChatRequestViolation): CoffeeChatRequestExceptionCode =
            when (violation) {
                CoffeeChatRequestViolation.STORY_BLANK,
                CoffeeChatRequestViolation.STORY_TOO_LONG,
                CoffeeChatRequestViolation.STORY_MALFORMED,
                -> INVALID_STORY
                CoffeeChatRequestViolation.PROPOSED_TIME_NOT_HALF_HOUR_UNIT -> PROPOSED_TIME_NOT_HALF_HOUR_UNIT
                CoffeeChatRequestViolation.PROPOSED_TIMES_DUPLICATED -> DUPLICATED_PROPOSED_TIME
                CoffeeChatRequestViolation.PLACE_NAME_INVALID,
                CoffeeChatRequestViolation.PLACE_ADDRESS_INVALID,
                -> INVALID_PLACE
                CoffeeChatRequestViolation.PLACE_MAP_URL_INVALID -> INVALID_PLACE_MAP_URL
                CoffeeChatRequestViolation.OPEN_CHAT_URL_INVALID -> INVALID_OPEN_CHAT_URL
                CoffeeChatRequestViolation.REQUEST_KEY_INVALID -> INVALID_REQUEST_KEY
                CoffeeChatRequestViolation.REJECT_DETAIL_BLANK,
                CoffeeChatRequestViolation.REJECT_DETAIL_TOO_LONG,
                CoffeeChatRequestViolation.REJECT_DETAIL_MALFORMED,
                CoffeeChatRequestViolation.REJECT_DETAIL_NOT_ALLOWED,
                -> INVALID_REJECT_REASON
            }
    }
}
