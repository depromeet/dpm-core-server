package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException

/**
 * 신청자가 제안한 만남 장소. 장소 검색 결과에서 고른 한 건의 이름·주소·지도 링크를 그대로 담는다.
 *
 * 서버는 이 값이 실제 검색 결과였는지 다시 확인하지 않는다. 그래서 형식만 검사한다.
 * - 이름과 주소는 비어 있을 수 없고 컬럼 크기를 넘을 수 없다. 글자 수는 유니코드 코드포인트로 센다.
 * - 지도 링크는 상대 화면에서 눌러 여는 값이라 `https://` 주소만 받는다([StrictHttpsUrl]). 호스트는 제한하지 않는다.
 * 길이 한도는 컬럼 크기에 맞춘 기술적 한도이며 기획에서 정한 글자 수 제한이 아니다.
 */
class CoffeeChatPlace private constructor(
    val name: String,
    val address: String,
    val mapUrl: String,
) {
    override fun equals(other: Any?): Boolean =
        other is CoffeeChatPlace && name == other.name && address == other.address && mapUrl == other.mapUrl

    override fun hashCode(): Int = 31 * (31 * name.hashCode() + address.hashCode()) + mapUrl.hashCode()

    override fun toString(): String = "CoffeeChatPlace(name=$name)"

    companion object {
        const val MAX_NAME_LENGTH = 100
        const val MAX_ADDRESS_LENGTH = 255
        const val MAX_MAP_URL_LENGTH = 500

        fun of(
            name: String,
            address: String,
            mapUrl: String,
        ): CoffeeChatPlace {
            if (name.isBlank() || name.codePointLength() > MAX_NAME_LENGTH) {
                throw InvalidCoffeeChatRequestException(CoffeeChatRequestViolation.PLACE_NAME_INVALID)
            }
            if (address.isBlank() || address.codePointLength() > MAX_ADDRESS_LENGTH) {
                throw InvalidCoffeeChatRequestException(CoffeeChatRequestViolation.PLACE_ADDRESS_INVALID)
            }
            StrictHttpsUrl.parse(mapUrl, MAX_MAP_URL_LENGTH)
                ?: throw InvalidCoffeeChatRequestException(CoffeeChatRequestViolation.PLACE_MAP_URL_INVALID)
            return CoffeeChatPlace(name, address, mapUrl)
        }

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(
            name: String,
            address: String,
            mapUrl: String,
        ): CoffeeChatPlace = CoffeeChatPlace(name, address, mapUrl)

        private fun String.codePointLength(): Int = codePointCount(0, length)
    }
}
