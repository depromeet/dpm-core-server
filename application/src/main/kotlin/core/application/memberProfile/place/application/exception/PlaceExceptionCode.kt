package core.application.memberProfile.place.application.exception

import core.application.common.exception.ExceptionCode
import org.springframework.http.HttpStatus

enum class PlaceExceptionCode(
    @JvmField val status: HttpStatus,
    @JvmField val code: String,
    @JvmField val message: String,
) : ExceptionCode {
    MISSING_QUERY(HttpStatus.BAD_REQUEST, "PLACE-400-01", "query 파라미터는 필수입니다"),
    QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "PLACE-429-01", "일일 장소 검색 한도를 초과했습니다"),
    NAVER_API_CALL_FAILED(HttpStatus.BAD_GATEWAY, "PLACE-502-01", "장소 검색 API 호출에 실패했습니다"),
    ;

    override fun getStatus(): HttpStatus = status

    override fun getCode(): String = code

    override fun getMessage(): String = message
}
