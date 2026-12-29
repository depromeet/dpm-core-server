package core.application.community.meetup.presentation.controller

import core.application.common.exception.CustomResponse
import core.application.community.meetup.application.service.MeetupCommandService
import core.application.community.meetup.application.service.MeetupQueryService
import core.application.community.meetup.presentation.request.MeetupCreateRequest
import core.application.community.meetup.presentation.request.MeetupOpenChatUpdateRequest
import core.application.community.meetup.presentation.request.MeetupUpdateRequest
import core.application.community.meetup.presentation.response.MeetupCreatedResponse
import core.application.community.meetup.presentation.response.MeetupDetailResponse
import core.application.community.meetup.presentation.response.MeetupOpenChatResponse
import core.application.security.annotation.CurrentMemberId
import core.domain.community.meetup.vo.MeetupId
import core.domain.member.vo.MemberId
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class MeetupCommandController(
    private val meetupCommandService: MeetupCommandService,
    private val meetupQueryService: MeetupQueryService,
) : MeetupCommandApi {
    @PreAuthorize("hasAuthority('create:meetup')")
    @PostMapping("/v1/community/meetups")
    override fun create(
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: MeetupCreateRequest,
    ): CustomResponse<MeetupCreatedResponse> = CustomResponse.created(meetupCommandService.create(memberId, request))

    @PreAuthorize("hasAuthority('update:meetup')")
    @PatchMapping("/v1/community/meetups/{meetupId}")
    override fun update(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: MeetupUpdateRequest,
    ): CustomResponse<MeetupDetailResponse> {
        meetupCommandService.update(meetupId, memberId, request)
        return CustomResponse.ok(meetupQueryService.getDetail(meetupId, memberId))
    }

    @PreAuthorize("hasAuthority('update:meetup')")
    @DeleteMapping("/v1/community/meetups/{meetupId}")
    override fun cancel(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
    ): CustomResponse<Void> {
        meetupCommandService.cancel(meetupId, memberId)
        return CustomResponse.noContent()
    }

    @PreAuthorize("hasAuthority('update:meetup')")
    @PutMapping("/v1/community/meetups/{meetupId}/open-chat")
    override fun updateOpenChat(
        @PathVariable(name = "meetupId") meetupId: MeetupId,
        @CurrentMemberId memberId: MemberId,
        @Valid @RequestBody request: MeetupOpenChatUpdateRequest,
    ): CustomResponse<MeetupOpenChatResponse> =
        CustomResponse.ok(
            meetupCommandService.updateOpenChat(meetupId, memberId, request),
        )
}
