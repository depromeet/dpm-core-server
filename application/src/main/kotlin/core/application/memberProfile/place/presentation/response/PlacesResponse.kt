package core.application.memberProfile.place.presentation.response

import core.domain.memberProfile.place.vo.PlaceResult

data class PlacesResponse(
    val places: List<PlaceItemResponse>,
) {
    companion object {
        fun from(results: List<PlaceResult>): PlacesResponse =
            PlacesResponse(results.map { PlaceItemResponse.from(it) })
    }
}

data class PlaceItemResponse(
    val name: String,
    val address: String,
    val naverMapUrl: String,
) {
    companion object {
        fun from(result: PlaceResult): PlaceItemResponse =
            PlaceItemResponse(
                name = result.name,
                address = result.address,
                naverMapUrl = result.naverMapUrl,
            )
    }
}
