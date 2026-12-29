package core.application.coffeeChat.banner.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class CoffeeChatBannerExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_TEXT(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_BANNER-400-01", "문구는 공백일 수 없고 255자를 넘을 수 없습니다"),
    INVALID_LINK_URL(
        HttpStatus.BAD_REQUEST,
        "COFFEE_CHAT_BANNER-400-02",
        "이동 링크는 2048자 이하의 https 주소여야 합니다",
    ),
    INVALID_PERIOD(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_BANNER-400-03", "노출 시작 시각은 종료 시각보다 빨라야 합니다"),
    INVALID_IMAGE(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_BANNER-400-04", "배너에 사용할 수 없는 이미지입니다"),
    INVALID_DISPLAY_ORDER(HttpStatus.BAD_REQUEST, "COFFEE_CHAT_BANNER-400-05", "표시 순서는 0 이상이어야 합니다"),
    BANNER_NOT_FOUND(HttpStatus.NOT_FOUND, "COFFEE_CHAT_BANNER-404-01", "배너를 찾을 수 없습니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
