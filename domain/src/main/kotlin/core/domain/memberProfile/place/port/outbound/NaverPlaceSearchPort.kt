package core.domain.memberProfile.place.port.outbound

import core.domain.memberProfile.place.vo.PlaceResult

interface NaverPlaceSearchPort {
    fun search(query: String): List<PlaceResult>
}
