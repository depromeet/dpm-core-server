package core.application.memberProfile.place.application.service

import core.application.memberProfile.place.application.exception.NaverApiCallFailedException
import core.application.memberProfile.place.application.exception.PlaceQueryMissingException
import core.application.memberProfile.place.application.exception.PlaceQuotaExceededException
import core.domain.memberProfile.place.exception.NaverApiException
import core.domain.memberProfile.place.port.outbound.NaverPlaceSearchPort
import core.domain.memberProfile.place.vo.PlaceResult
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class PlaceQueryServiceTest {
    private lateinit var port: FakeNaverPlaceSearchPort
    private lateinit var service: PlaceQueryService

    @BeforeEach
    fun setUp() {
        port = FakeNaverPlaceSearchPort()
        service = PlaceQueryService(port)
    }

    @Test
    fun `query가 blank이면 PlaceQueryMissingException 발생`() {
        assertThatThrownBy { service.search("   ") }
            .isInstanceOf(PlaceQueryMissingException::class.java)
    }

    @Test
    fun `정상 검색 시 PlaceResult가 PlacesResponse로 변환됨`() {
        port.results =
            listOf(
                PlaceResult(name = "마루360", address = "서울 강남구 테헤란로 427", naverMapUrl = "https://map.naver.com/p/entry/place/1234"),
                PlaceResult(name = "스파크플러스", address = "서울 강남구 선릉로 112", naverMapUrl = "https://map.naver.com/p/entry/place/5678"),
            )

        val response = service.search("마루360")

        assertThat(response.places).hasSize(2)
        assertThat(response.places[0].name).isEqualTo("마루360")
        assertThat(response.places[0].address).isEqualTo("서울 강남구 테헤란로 427")
        assertThat(response.places[0].naverMapUrl).isEqualTo("https://map.naver.com/p/entry/place/1234")
        assertThat(response.places[1].name).isEqualTo("스파크플러스")
    }

    @Test
    fun `NCloud에서 429 오면 PlaceQuotaExceededException 발생`() {
        port.throwException = NaverApiException(statusCode = 429, body = "quota exceeded")

        assertThatThrownBy { service.search("마루360") }
            .isInstanceOf(PlaceQuotaExceededException::class.java)
    }

    @Test
    fun `NCloud에서 500 오면 NaverApiCallFailedException 발생`() {
        port.throwException = NaverApiException(statusCode = 500, body = "internal server error")

        assertThatThrownBy { service.search("마루360") }
            .isInstanceOf(NaverApiCallFailedException::class.java)
    }
}

class FakeNaverPlaceSearchPort : NaverPlaceSearchPort {
    var results: List<PlaceResult> = emptyList()
    var throwException: NaverApiException? = null

    override fun search(query: String): List<PlaceResult> {
        throwException?.let { throw it }
        return results
    }
}
