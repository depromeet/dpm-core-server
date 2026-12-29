package core.application.community.meetup.presentation.response

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

@Schema(description = "모임 목록 응답 (GET /meetups)")
data class MeetupsResponse(
    val meetups: List<MeetupSummaryResponse>,
) {
    /** SessionRosterResponse 와 동일한 패턴 — 서버에서 저장하지 않고 응답 생성 시 계산한다. */
    val totalElements: Int
        get() = meetups.size
}

@Schema(description = "모임 요약 아이템")
data class MeetupSummaryResponse(
    val meetupId: Long,
    @field:Schema(description = "MeetupCategory enum .name")
    val category: String,
    val title: String,
    val description: String,
    @field:Schema(description = "Asia/Seoul ISO-8601 오프셋 없음")
    val meetAt: LocalDateTime,
    @field:Schema(description = "네이버 장소 이름 — 목록 요약 표기용. 클라이언트가 자동 네비게이션에 사용하지 않음")
    val placeName: String,
    val participantCount: Int,
    val capacity: Int,
    @field:Schema(description = "MeetupStatus enum .name — OPEN/FULL")
    val status: String,
    val representativeImageUrl: String? = null,
    val hostMemberId: Long,
    val isJoined: Boolean,
    val isHost: Boolean,
)
