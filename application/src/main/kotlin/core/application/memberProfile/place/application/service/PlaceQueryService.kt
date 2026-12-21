package core.application.memberProfile.place.application.service

import core.application.memberProfile.place.application.exception.NaverApiCallFailedException
import core.application.memberProfile.place.application.exception.PlaceQueryMissingException
import core.application.memberProfile.place.application.exception.PlaceQuotaExceededException
import core.application.memberProfile.place.presentation.response.PlacesResponse
import core.domain.memberProfile.place.exception.NaverApiException
import core.domain.memberProfile.place.port.outbound.NaverPlaceSearchPort
import org.springframework.stereotype.Service

@Service
class PlaceQueryService(
    private val naverPlaceSearchPort: NaverPlaceSearchPort,
) {
    fun search(query: String): PlacesResponse {
        if (query.isBlank()) throw PlaceQueryMissingException()
        return try {
            val results = naverPlaceSearchPort.search(query)
            PlacesResponse.from(results)
        } catch (e: NaverApiException) {
            if (e.statusCode == 429) throw PlaceQuotaExceededException()
            throw NaverApiCallFailedException()
        }
    }
}
