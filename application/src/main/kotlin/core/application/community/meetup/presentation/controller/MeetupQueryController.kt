package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.application.service.MeetupQueryService
import core.application.community.meetup.application.service.MyMeetupPeriod
import core.application.community.meetup.application.service.MyMeetupRole
import core.application.community.meetup.presentation.response.MeetupDetailResponse
import core.application.community.meetup.presentation.response.MeetupShareResponse
import core.application.community.meetup.presentation.response.MeetupsResponse
import core.application.community.meetup.presentation.response.MyMeetupsResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetupQueryController(
    private val meetupQueryService: MeetupQueryService,
) : MeetupQueryApi {
    @PreAuthorize("hasAuthority('read:meetup')")
    @GetMapping("/v1/community/meetups")
    override fun list(
        @RequestParam(name = "category", required = false) category: String?,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MeetupsResponse> = CustomResponse.ok(meetupQueryService.listActive(category, memberId))

    @PreAuthorize("hasAuthority('read:meetup')")
    @GetMapping("/v1/community/meetups/{meetupId}")
    override fun getDetail(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MeetupDetailResponse> = CustomResponse.ok(meetupQueryService.getDetail(meetupId, memberId))

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/v1/community/meetups/my")
    override fun listMy(
        @RequestParam(name = "period", required = false, defaultValue = "UPCOMING") period: MyMeetupPeriod,
        @RequestParam(name = "role", required = false, defaultValue = "ALL") role: MyMeetupRole,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MyMeetupsResponse> = CustomResponse.ok(meetupQueryService.listMy(memberId, period, role))

    @PreAuthorize("hasAuthority('read:meetup')")
    @GetMapping("/v1/community/meetups/{meetupId}/share")
    override fun getShare(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
    ): CustomResponse<MeetupShareResponse> = CustomResponse.ok(meetupQueryService.getShare(meetupId))
}
