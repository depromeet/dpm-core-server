package core.application.community.meetup.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank

@Schema(description = "모임 오픈채팅 링크 등록·수정 요청 (PUT /open-chat)")
data class MeetupOpenChatUpdateRequest(
    @field:NotBlank(message = "오픈채팅 링크는 필수입니다")
    @field:Schema(description = "https:// 로 시작하는 오픈채팅 링크")
    val link: String,
)
