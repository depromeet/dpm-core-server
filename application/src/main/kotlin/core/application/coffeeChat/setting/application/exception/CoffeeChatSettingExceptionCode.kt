package core.application.coffeeChat.setting.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class CoffeeChatSettingExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_TIME_FORMAT(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_SETTING-400-01",
        "시각은 HH:mm 형식이어야 하고 24:00 은 끝 시각에만 쓸 수 있습니다",
    ),
    NOT_HALF_HOUR_UNIT(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-02", "시각은 30분 단위로 입력해야 합니다"),
    EMPTY_DAYS(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-03", "요일을 하나 이상 선택해야 합니다"),
    DUPLICATED_DAY(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-04", "한 줄에 같은 요일을 두 번 넣을 수 없습니다"),
    REVERSED_TIME(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-05", "끝 시각은 시작 시각보다 늦어야 합니다"),
    OVERLAPPED_TIME(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-06", "같은 요일에 겹치는 시간이 있습니다"),
    MEMO_TOO_LONG(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-07", "메모는 255자를 넘을 수 없습니다"),
    TOO_MANY_AVAILABLE_TIMES(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_SETTING-400-08", "가능한 시간은 336줄을 넘을 수 없습니다"),
    CANNOT_OPEN_WITHOUT_AVAILABLE_TIME(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_SETTING-409-01",
        "가능한 시간을 한 개 이상 등록해야 커피챗을 열 수 있습니다",
    ),
    CANNOT_OPEN_WITHOUT_BUSINESS_CARD(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_SETTING-409-02",
        "명함을 등록해야 커피챗을 열 수 있습니다",
    ),
    CANNOT_OPEN_WITH_PRIVATE_BUSINESS_CARD(
        HttpStatus.CONFLICT,
        "COFFEE_CHAT_SETTING-409-03",
        "명함을 공개해야 커피챗을 열 수 있습니다",
    ),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
