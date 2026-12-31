package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "모임 공유 데이터 (GET /meetups/{id}/share). QR 은 클라이언트가 shareUrl 로 자체 생성")
data class MeetupShareResponse(
    val meetupId: Long,
    val title: String,
    @field:Schema(description = "MeetupCategory enum .name")
    val category: String,
    @field:Schema(description = "Asia/Seoul ISO-8601 오프셋 없음")
    val meetAt: LocalDateTime,
    val placeName: String,
    val participantCount: Int,
    val capacity: Int,
    @field:Schema(description = "앱 딥링크(앱 미설치 시 웹 미리보기 fallback)")
    val shareUrl: String,
)
