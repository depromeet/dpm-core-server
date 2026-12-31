package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.application.service.MeetupParticipantCommandService
import core.application.community.meetup.presentation.response.MeetupJoinedResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetupParticipantController(
    private val participantCommandService: MeetupParticipantCommandService,
) : MeetupParticipantApi {
    @PreAuthorize("hasAuthority('participant_create:meetup')")
    @PostMapping("/v1/community/meetups/{meetupId}/participants")
    override fun join(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<MeetupJoinedResponse> = CustomResponse.created(participantCommandService.join(meetupId, memberId))

    @PreAuthorize("hasAuthority('participant_create:meetup')")
    @DeleteMapping("/v1/community/meetups/{meetupId}/participants/me")
    override fun leave(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<Void> {
        participantCommandService.leave(meetupId, memberId)
        return CustomResponse.noContent()
    }
}
