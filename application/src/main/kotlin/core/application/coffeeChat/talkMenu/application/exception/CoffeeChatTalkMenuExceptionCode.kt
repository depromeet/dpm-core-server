package core.application.coffeeChat.talkMenu.application.exception

import core.application.common.exception.ExceptionCode
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.exception.CoffeeChatTalkMenuViolation
import org.springframework.http.HttpStatus

/**
 * 커피챗 토크 메뉴 오류 코드.
 * 400 은 운영진이 보낸 세트 본문만 고치면 되는 입력 오류다. 404-01 은 그 약속에서 고를 수 없는 메뉴,
 * 409-01 은 아직 일정이 확정되지 않았거나 확정에 이르지 못한 신청에서 토크 메뉴를 쓰려는 경우다.
 * 없는 신청과 당사자가 아닌 회원은 신청 API 와 같은 COFFEE_CHAT_REQUEST-404-02 로 답한다(이 목록에 없다).
 */
enum class CoffeeChatTalkMenuExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_MENU_COUNT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_TALK_MENU-400-01",
        "토크 메뉴는 한 세트 ${CoffeeChatTalkMenu.SET_SIZE}개를 한 번에 등록해야 합니다",
    ),
    INVALID_MENU_CONTENT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_TALK_MENU-400-02",
        "토크 메뉴 문구는 1자 이상 ${CoffeeChatTalkMenu.MAX_CONTENT_LENGTH}자 이하의 한 줄이어야 합니다",
    ),
    DUPLICATED_MENU_CONTENT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_TALK_MENU-400-03",
        "한 세트에 같은 문구의 토크 메뉴를 두 번 넣을 수 없습니다",
    ),
    MENU_NOT_FOUND(HttpStatus.NOT_FOUND, "COFFEE_CHAT_TALK_MENU-404-01", "이 커피챗에서 고를 수 없는 토크 메뉴입니다"),
    REQUEST_NOT_CONFIRMED(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_TALK_MENU-409-01",
        "일정이 확정된 커피챗에서만 토크 메뉴를 쓸 수 있습니다",
    ),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message

    companion object {
        /** 도메인이 알려 준 세트 입력 규칙 위반에 대응하는 오류 코드. */
        fun of(violation: CoffeeChatTalkMenuViolation): CoffeeChatTalkMenuExceptionCode =
            when (violation) {
                CoffeeChatTalkMenuViolation.COUNT_MISMATCH -> INVALID_MENU_COUNT
                CoffeeChatTalkMenuViolation.CONTENT_BLANK,
                CoffeeChatTalkMenuViolation.CONTENT_TOO_LONG,
                CoffeeChatTalkMenuViolation.CONTENT_MALFORMED,
                -> INVALID_MENU_CONTENT
                CoffeeChatTalkMenuViolation.CONTENT_DUPLICATED -> DUPLICATED_MENU_CONTENT
            }
    }
}
