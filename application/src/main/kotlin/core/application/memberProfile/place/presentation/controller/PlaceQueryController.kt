package core.application.memberProfile.place.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.memberProfile.place.application.service.PlaceQueryService
import core.application.memberProfile.place.presentation.response.PlacesResponse
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class PlaceQueryController(
    private val placeQueryService: PlaceQueryService,
) : PlaceQueryApi {
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/places/search")
    override fun searchPlaces(
        @RequestParam query: String,
    ): CustomResponse<PlacesResponse> = CustomResponse.ok(placeQueryService.search(query))
}
