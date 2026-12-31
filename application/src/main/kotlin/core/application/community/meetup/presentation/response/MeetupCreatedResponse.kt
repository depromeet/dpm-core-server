package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "모임 개설 응답 (POST /meetups)")
data class MeetupCreatedResponse(
    val meetupId: Long,
    @field:Schema(description = "MeetupStatus enum .name — 생성 직후에는 OPEN")
    val status: String,
)
