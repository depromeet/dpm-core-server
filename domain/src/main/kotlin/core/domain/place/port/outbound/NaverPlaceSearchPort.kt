package core.domain.place.port.outbound

import core.domain.place.vo.PlaceResult

interface NaverPlaceSearchPort {
    fun search(query: String): List<PlaceResult>
}
