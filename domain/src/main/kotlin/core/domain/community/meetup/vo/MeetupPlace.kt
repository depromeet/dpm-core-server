package core.domain.community.meetup.vo

/**
 * 네이버 장소 검색 결과 스냅샷.
 * `PlaceItemResponse`(core.application.place) 와 1:1 동일한 3필드.
 * `naverMapUrl` 은 **표시 전용** 이며 클라이언트가 자동 네비게이션에 사용하지 않는다.
 * 직접 입력 장소는 `naverMapUrl`, `address` 가 빈 문자열일 수 있다.
 */
data class MeetupPlace(
    val name: String,
    val address: String,
    val naverMapUrl: String,
) {
    init {
        require(name.isNotBlank()) { "장소 이름은 공백일 수 없습니다" }
        require(name.length <= MAX_NAME_LENGTH) { "장소 이름은 $MAX_NAME_LENGTH 자 이내여야 합니다" }
        require(address.length <= MAX_ADDRESS_LENGTH) { "장소 주소는 $MAX_ADDRESS_LENGTH 자 이내여야 합니다" }
        require(naverMapUrl.length <= MAX_URL_LENGTH) { "네이버 링크는 $MAX_URL_LENGTH 자 이내여야 합니다" }
        if (naverMapUrl.isNotEmpty()) {
            require(naverMapUrl.startsWith("https://")) { "네이버 링크는 https:// 로 시작해야 합니다" }
        }
    }

    companion object {
        const val MAX_NAME_LENGTH = 200
        const val MAX_ADDRESS_LENGTH = 300
        const val MAX_URL_LENGTH = 500
    }
}
