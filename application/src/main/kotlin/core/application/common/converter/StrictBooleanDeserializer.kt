package core.application.common.converter

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonDeserializer

/**
 * JSON 의 true·false 토큰만 Boolean 으로 받는다.
 *
 * Jackson 기본 동작은 숫자 1·0 과 문자열 "true"·"false" 도 Boolean 으로 바꿔 준다.
 * 다른 회원에게 노출되는 상태처럼 잘못된 타입이 조용히 값을 바꾸면 안 되는 필드에만 붙인다. 전역 설정은 바꾸지 않는다.
 * JSON null 과 필드 생략은 이 클래스를 거치지 않고 null 이 된다.
 */
class StrictBooleanDeserializer : JsonDeserializer<Boolean?>() {
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Boolean? =
        when (parser.currentToken()) {
            JsonToken.VALUE_TRUE -> true
            JsonToken.VALUE_FALSE -> false
            else -> context.reportInputMismatch(Boolean::class.javaObjectType, "true 또는 false 여야 합니다")
        }
}
