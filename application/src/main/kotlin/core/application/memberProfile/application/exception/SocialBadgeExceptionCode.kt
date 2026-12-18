package core.application.memberProfile.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class SocialBadgeExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    INVALID_URL(HttpStatus.BAD_REQUEST, "SOCIAL_BADGE-400-01", "url 은 공백일 수 없고 2048자를 넘을 수 없습니다"),
    TOO_MANY_BADGES(HttpStatus.BAD_REQUEST, "SOCIAL_BADGE-400-02", "링크는 최대 5개까지 등록할 수 있습니다"),
    DUPLICATE_TYPE(HttpStatus.CONFLICT, "SOCIAL_BADGE-409-01", "같은 타입을 중복으로 포함할 수 없습니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
