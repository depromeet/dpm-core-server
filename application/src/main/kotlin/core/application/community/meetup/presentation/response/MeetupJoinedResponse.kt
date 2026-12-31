package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "모임 참여 응답 (POST /meetups/{id}/participants)")
data class MeetupJoinedResponse(
    val meetupId: Long,
    val participantCount: Int,
    val capacity: Int,
    @field:Schema(description = "개설자가 오픈채팅 링크를 등록했는지 여부")
    val openChatRegistered: Boolean,
)
